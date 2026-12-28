-- Compy for Rex: lets the Compy app show an agent's conversation as a chat.
-- It knows Claude Code, Codex, Pi and Rip.
--
-- The app's chat screen copies a command that installs this file. By hand: put
-- it next to your init.lua and load it from there:
--
--   pcall(dofile, os.getenv("HOME") .. "/.config/rex/compy.lua")
--
-- then reload (`rex config reload`). The pcall keeps the rest of init.lua
-- working on a machine that doesn't have this file. It adds three actions:
-- compy_transcript finds the transcript of the agent running in a pane and
-- returns part of it, with images left out and referenced by position;
-- compy_image returns one of those images, in parts; and compy_images lists
-- every image in the transcript. They read nothing else: the pane's agent
-- decides the file, and callers can't name one.

local terminal = "com.superlogical.terminal"
local VERSION = 7
local DEFAULT_BYTES = 256 * 1024
-- Rex caps the whole control reply at 1 MiB. Reserve space for the envelope,
-- session identity and offsets. Lines are JSON strings inside that reply.
local MAX_BYTES = 960 * 1024
-- Apply one raw record limit to history, live updates, gallery and image reads.
local MAX_RECORD = 64 * 1024 * 1024
local READ_CHUNK = 256 * 1024
-- Base64 this long or longer is an image or document, sent apart from its line.
local MIN_BLOB = 200
local BLOB_PART = 512 * 1024
local MAX_LISTED_IMAGES = 300
local BLOB = '"data":"'

local function read_file(path)
  local f = io.open(path, "rb")
  if not f then return nil end
  local data = f:read("*a")
  f:close()
  return data
end

local function base(path)
  return path and (path:match("([^/]+)$")) or nil
end

local AGENTS = { claude = "claude", codex = "codex", pi = "pi", rip = "rip" }

-- Which agent a pane's foreground process is, from its name, argv[0] or script.
local function agent_of(fg)
  -- Counted rather than ipairs, which stops at the first name that's missing.
  local names = { base(fg.argv0), base(fg.invoked_path), fg.name, base(fg.script) }
  for i = 1, 4 do
    local agent = names[i] and AGENTS[names[i]]
    if agent then return agent end
  end
  -- Pi is a script that node runs, known by the package it is in when not by its name.
  if type(fg.script) == "string" and fg.script:find("pi-coding-agent", 1, true) then return "pi" end
  return nil
end

-- A string as one word of a shell command.
local function quote(text)
  return "'" .. text:gsub("'", "'\\''") .. "'"
end

-- The lines a command prints, or none when it can't be run. `argv` is the command and its
-- arguments, one to a word. Rex runs commands with rex.exec; before that there was io.popen.
local function run(argv)
  local text
  if rex.exec then
    local ok, result = pcall(rex.exec, argv)
    text = ok and type(result) == "table" and result.stdout or nil
  elseif io.popen then
    local words = {}
    for i = 1, #argv do words[i] = quote(argv[i]) end
    local p = io.popen(table.concat(words, " ") .. " 2>/dev/null")
    if p then
      text = p:read("*a")
      p:close()
    end
  end
  local lines = {}
  if type(text) ~= "string" then return lines end
  for line in text:gmatch("[^\n]+") do lines[#lines + 1] = line end
  return lines
end

-- Only a single transcript open for writing identifies a conversation. An agent
-- may also read other sessions, and can switch sessions without changing PID.
local function open_file(pid, pattern)
  pid = string.format("%d", pid)
  local lines = run{ "lsof", "-nP", "-p", pid, "-Ffan" }
  local proc = #lines == 0
  if proc then lines = run{ "ls", "-l", "/proc/" .. pid .. "/fd" } end
  local path, writable
  for _, line in ipairs(lines) do
    local candidate
    if proc then
      candidate = line:match("^l.w.* %-> (/.*)$")
    elseif line:sub(1, 1) == "f" then
      writable = false
    elseif line:sub(1, 1) == "a" then
      writable = line == "aw" or line == "au"
    elseif writable then
      candidate = line:match("^n(/.*)$")
    end
    if candidate and candidate:match(pattern) then
      if path and path ~= candidate then return nil end
      path = candidate
    end
  end
  return path
end

-- Claude Code's folder name for a working directory. It replaces everything
-- but ASCII letters and digits with "-", counting as JavaScript does: once for
-- most characters, twice for those of four bytes, such as emoji. A name over
-- 200 long is cut there and ends in a hash of the whole path.
local function claude_project(cwd)
  local name, hash = {}, 0
  local function unit(code)
    hash = (hash * 31 + code) % 4294967296
  end
  local i, n = 1, #cwd
  while i <= n do
    local b = cwd:byte(i)
    local len = (b < 192 and 1) or (b < 224 and 2) or (b < 240 and 3) or 4
    if b < 128 then
      unit(b)
      local c = string.char(b)
      name[#name + 1] = c:match("^[A-Za-z0-9]$") and c or "-"
    elseif len == 1 then
      -- Part of no character.
      unit(0xFFFD)
      name[#name + 1] = "-"
    else
      local code = b % (len == 2 and 32 or len == 3 and 16 or 8)
      for k = 1, len - 1 do
        code = code * 64 + ((cwd:byte(i + k) or 128) % 64)
      end
      if code >= 0x10000 then
        code = code - 0x10000
        unit(0xD800 + math.floor(code / 1024))
        unit(0xDC00 + code % 1024)
        name[#name + 1] = "--"
      else
        unit(code)
        name[#name + 1] = "-"
      end
    end
    i = i + len
  end
  name = table.concat(name)
  if #name <= 200 then return name end
  -- The hash is a signed 32-bit number, written without its sign in base 36.
  if hash >= 2147483648 then hash = 4294967296 - hash end
  local digits, text = "0123456789abcdefghijklmnopqrstuvwxyz", ""
  repeat
    local d = hash % 36
    text = digits:sub(d + 1, d + 1) .. text
    hash = (hash - d) / 36
  until hash == 0
  return name:sub(1, 200) .. "-" .. text
end

-- Each agent keeps its transcript somewhere of its own.
local locators = {}

-- Claude Code: <config>/sessions/<pid>.json names the session, and the
-- transcript is <config>/projects/<the cwd's folder name>/<id>.jsonl.
locators.claude = function(fg, home)
  local dir = os.getenv("CLAUDE_CONFIG_DIR") or (home .. "/.claude")
  local text = read_file(dir .. "/sessions/" .. tostring(fg.pid) .. ".json")
  if not text then return nil end
  local ok, session = pcall(rex.json.decode, text)
  if not ok or type(session) ~= "table" or type(session.sessionId) ~= "string" then return nil end
  if session.pid and tonumber(session.pid) ~= fg.pid then return nil end
  local cwd = session.cwd or fg.cwd
  if type(cwd) ~= "string" or cwd == "" or not session.sessionId:match("^[%w_%-]+$") then return nil end
  return dir .. "/projects/" .. claude_project(cwd) .. "/" .. session.sessionId .. ".jsonl", session.sessionId
end

-- Pi and Codex have no PID file. Never fall back to the newest conversation
-- in the folder: another pane can be running there.
locators.codex = function(fg)
  return open_file(fg.pid, "/rollout%-[^/]*%.jsonl$")
end

locators.pi = function(fg)
  return open_file(fg.pid, "/sessions/%-%-[^/]*%-%-/[^/]*%.jsonl$")
end

-- Rip locks its transcript and tries to write a .pid beside it. The marker
-- alone can outlive a crash and match a new process that reused the PID.
locators.rip = function(fg)
  local path = open_file(fg.pid, "/%.rip/sessions/%-%-[^/]*%-%-/[^/]*%.jsonl$")
  local owner = path and read_file(path:gsub("%.jsonl$", ".pid"))
  if owner and tonumber(owner) ~= fg.pid then return nil end
  return path
end

-- Rex limits Lua pattern work. Find delimiters literally, and validate only small
-- slices, never a pattern spanning an entire photo. Share the same indices across
-- transcript, gallery and image reads. s and e include the prefix and closing quote.
local function blobs(line, prefix, invalid, minimum)
  local at, index = 1, 0
  return function()
    while true do
      local s, p = line:find(prefix, at, true)
      if not s then return end
      local e = line:find('"', p + 1, true)
      if not e then return end
      at = e + 1
      local first = p + 1
      if prefix == '"data:image/' then
        local mime = line:sub(first, math.min(e - 1, first + 127)):match('^[%w.+%-]+;base64,')
        first = mime and first + #mime or e + 1
      end
      if e - first >= minimum then
        local valid = true
        for i = first, e - 1, 4096 do
          if line:sub(i, math.min(i + 4095, e - 1)):find(invalid) then valid = false; break end
        end
        if valid then
          index = index + 1
          return s, e, index, e - first
        end
      end
    end
  end
end

local function replace_blobs(line, prefix, invalid, minimum, replacement)
  local parts, at = {}, 1
  for s, e, index, bytes in blobs(line, prefix, invalid, minimum) do
    parts[#parts + 1] = line:sub(at, s - 1)
    parts[#parts + 1] = replacement(index, bytes)
    at = e + 1
  end
  if at == 1 then return line end
  parts[#parts + 1] = line:sub(at)
  return table.concat(parts)
end

-- A line with its long base64 blobs replaced by where they are: the line's
-- offset and the blob's place in it, which compy_image takes.
local function tidy(line, offset)
  if #line >= MIN_BLOB and line:find(BLOB, 1, true) then
    line = replace_blobs(line, BLOB, '[^%w+/=]', MIN_BLOB, function(index, bytes)
      return '"data":"","compy_blob":{"offset":' .. string.format("%d", offset) .. ',"index":' .. index .. ',"bytes":' .. bytes .. '}'
    end)
  end
  -- Claude Code also keeps a copy of each image it read; the chat never needs it.
  if #line >= MIN_BLOB and line:find('"base64":"', 1, true) then
    line = replace_blobs(line, '"base64":"', '[^%w+/=]', MIN_BLOB, function() return '"base64":""' end)
  end
  -- Codex keeps each thought a second time, encrypted, and pictures inside addresses. Neither
  -- is something the chat can show, and both are long.
  if #line >= MIN_BLOB and line:find('"encrypted_content":"', 1, true) then
    line = replace_blobs(line, '"encrypted_content":"', '[^%w+/=_%-]', 0, function() return '"encrypted_content":""' end)
  end
  if #line >= MIN_BLOB and line:find('"data:image/', 1, true) then
    line = replace_blobs(line, '"data:image/', '[^%w+/=]', 0, function() return '"compy-image"' end)
  end
  -- Count the encoded string plus a separator. In particular, '<' can cost six
  -- bytes, and widening a backward read can bring in many records at once.
  local bytes = #line <= MAX_BYTES and #rex.json.encode(line) + 1
  if not bytes or bytes > MAX_BYTES then
    local kind = line:sub(1, 300):match('"type":"([%w_%-]+)"') or ""
    line = '{"type":"compy-omitted","bytes":' .. #line .. ',"was":"' .. kind .. '"}'
    bytes = #rex.json.encode(line) + 1
  end
  return line, bytes
end

-- Never commit a cursor inside a record, even if an enormous write is still
-- in progress. Keep pieces instead of recopying a whole photo for every chunk.
local function records(f, start, size)
  local chunk, from, pos = "", 1, start
  f:seek("set", start)
  return function()
    local offset, pieces = pos, {}
    while pos < size do
      if from > #chunk then
        chunk = f:read(math.min(READ_CHUNK, size - pos))
        if not chunk or #chunk == 0 then return end
        from = 1
      end
      local nl = chunk:find("\n", from, true)
      local last = nl or (#chunk + 1)
      pos = pos + last - from
      if pos - offset <= MAX_RECORD then
        pieces[#pieces + 1] = chunk:sub(from, last - 1)
      else
        pieces = nil
      end
      from = last + 1
      if nl then
        pos = pos + 1
        local line = pieces and table.concat(pieces) or '{"type":"compy-omitted","bytes":' .. (pos - offset - 1) .. '}'
        return offset, line, pos
      end
    end
  end
end

local function forward(f, start, size, budget)
  local lines, used, stop = {}, 0, start
  for offset, raw, next_pos in records(f, start, size) do
    local line, bytes = tidy(raw, offset)
    if used + bytes > budget and #lines > 0 then break end
    lines[#lines + 1] = line
    used, stop = used + bytes, next_pos
    if used >= budget then break end
  end
  return lines, stop
end

-- Complete lines ending at `stop`, about `budget` bytes of them, newest kept.
local function backward(f, stop, budget)
  local window = budget
  while true do
    local start = math.max(0, stop - window)
    f:seek("set", start)
    local data = f:read(stop - start) or ""
    local from = 1
    if start > 0 then
      local nl = data:find("\n", 1, true)
      if not nl then from = nil else from = nl + 1 end
    end
    if from and (from <= #data or start == 0) then
      local offsets = { from }
      while true do
        local nl = data:find("\n", offsets[#offsets], true)
        if not nl then break end
        offsets[#offsets + 1] = nl + 1
      end
      -- Keep the newest contiguous suffix. Advance by original file bytes, not
      -- the encoded length, so the next page ends exactly where this one begins.
      local lines, used, first = {}, 0, offsets[#offsets]
      for i = #offsets - 1, 1, -1 do
        local pos = offsets[i]
        local length = first - pos - 1
        local raw = length <= MAX_RECORD and data:sub(pos, first - 2) or '{"type":"compy-omitted","bytes":' .. length .. '}'
        local line, bytes = tidy(raw, start + pos - 1)
        if used + bytes > budget and #lines > 0 then break end
        lines[#lines + 1] = line
        used, first = used + bytes, pos
      end
      for i = 1, math.floor(#lines / 2) do
        local j = #lines - i + 1
        lines[i], lines[j] = lines[j], lines[i]
      end
      return lines, start + first - 1, start + offsets[#offsets] - 1
    end
    if start == 0 then return {}, stop, stop end
    if window >= MAX_RECORD + 2 then
      -- No complete record in the window. Find the previous boundary without
      -- retaining the rest of this record. Do not consume an unfinished write.
      local complete = data:sub(-1) == "\n"
      local first = start
      while first > 0 do
        local n = math.min(first, READ_CHUNK)
        f:seek("set", first - n)
        local prior = f:read(n)
        if not prior or #prior ~= n then return {}, stop, stop end
        local nl = prior:reverse():find("\n", 1, true)
        if nl then first = first - nl + 1; break end
        first = first - n
      end
      if not complete then return {}, first, first end
      return { '{"type":"compy-omitted","bytes":' .. (stop - first - 1) .. '}' }, first, stop
    end
    window = math.min(window * 4, MAX_RECORD + 2)
  end
end

-- Pi, Rip and Codex give the session an ID in the first line. Don't read an
-- unbounded line (or include arbitrary message text) to identify the file.
local function header_id(f)
  local prefix = f:read(16384) or ""
  if #prefix == 16384 and not prefix:find("\n", 1, true) then
    prefix = prefix .. (f:read(READ_CHUNK - #prefix) or "")
  end
  f:seek("set", 0)
  local nl = prefix:find("\n", 1, true)
  if not nl then return nil end
  local line = prefix:sub(1, nl - 1)
  local ok, header = pcall(rex.json.decode, line)
  if not ok or type(header) ~= "table" then return nil end
  local record
  if header.type == "session" then record = header end
  if header.type == "session_meta" then record = header.payload end
  local id = type(record) == "table" and record.id
  if type(id) == "string" and #id <= 128 and id:match("^[%w_%.%-]+$") then return id end
end

-- The transcript of the agent in the pane: the open file, or a result saying why not.
local function open_transcript(ctx)
  local info = { version = VERSION, block_id = ctx.block_id, available = false, session = "" }
  -- rex.block.call targets the block in this action's context, not the focused pane.
  if not ctx.block_id or ctx.block_id == "" then info.reason = "no_block"; return nil, info end
  local p = rex.block.call(terminal, "process", {})
  local fg = p and p.foreground
  if not fg or type(fg.pid) ~= "number" or fg.pid <= 0 then info.reason = "no_process"; return nil, info end
  info.agent = agent_of(fg)
  if not info.agent then info.reason = "no_agent"; return nil, info end
  local path, session = locators[info.agent](fg, p.home or os.getenv("HOME") or "")
  local f = path and io.open(path, "rb")
  -- A path alone cannot distinguish two conversations that reused a filename.
  session = session or (f and header_id(f))
  if not session then
    if f then f:close() end
    info.reason = "no_session"
    return nil, info
  end
  info.available, info.session = true, path .. "#" .. session
  return f, info
end

local function transcript(ctx, args)
  local f, info = open_transcript(ctx)
  if not info.available then return info end
  -- A new session has no transcript until its first message.
  if not f then
    info.size, info.start, info.stop, info.lines = 0, 0, 0, {}
    return info
  end
  local size = f:seek("end")
  -- At least a little: with no budget the search for a whole line would never widen.
  local budget = math.max(4096, math.min(MAX_BYTES, tonumber(args.max_bytes) or DEFAULT_BYTES))
  local lines, start, stop
  local after = tonumber(args.after)
  if after and after >= 0 and after <= size then
    start = after
    lines, stop = forward(f, after, size, budget)
  else
    -- No offset (or the file shrank): the newest lines, or those before `before`.
    lines, start, stop = backward(f, math.max(0, math.min(size, tonumber(args.before) or size)), budget)
  end
  f:close()
  info.size, info.start, info.stop, info.lines = size, start, stop, lines
  return info
end

-- The index-th long blob of the line at offset, counted as tidy counts them.
local function blob_at(f, offset, index)
  local size = f:seek("end")
  if offset < 0 or offset >= size then return nil end
  local _, line = records(f, offset, size)()
  if not line then return nil end
  for s, e, n in blobs(line, BLOB, '[^%w+/=]', MIN_BLOB) do
    if n == index then return line:sub(s + #BLOB, e - 1) end
  end
  return nil
end

-- One part of an image (or other blob) that compy_transcript left out, as base64.
local function image(ctx, args)
  local f, info = open_transcript(ctx)
  if not f then info.available = false; return info end
  local data = blob_at(f, tonumber(args.offset) or 0, tonumber(args.index) or 1)
  f:close()
  if not data then info.available = false; return info end
  local from = math.max(0, tonumber(args.from) or 0)
  local part = data:sub(from + 1, from + BLOB_PART)
  info.bytes, info.from, info.data, info.done = #data, from, part, from + #part >= #data
  return info
end

-- Every image in the transcript, newest last: where each is and how big.
local function images(ctx, args)
  local f, info = open_transcript(ctx)
  if not f then
    info.images = {}
    return info
  end
  local found = {}
  for offset, line in records(f, 0, f:seek("end")) do
    if line:find('"type":"image"', 1, true) then
      for s, _, n, bytes in blobs(line, BLOB, '[^%w+/=]', MIN_BLOB) do
        -- Only images, not documents: an image block opens just before its data.
        if line:sub(math.max(1, s - 160), s):find('"type":"image"', 1, true) then
          found[#found + 1] = { offset = offset, index = n, bytes = bytes }
        end
      end
    end
  end
  f:close()
  local first = math.max(1, #found - MAX_LISTED_IMAGES + 1)
  local list = {}
  for i = first, #found do list[#list + 1] = found[i] end
  info.images = list
  return info
end

rex.action{
  name = "compy_transcript",
  title = "Compy: Read Agent Transcript",
  args = { after = "number?", before = "number?", max_bytes = "number?" },
  run = transcript,
}

rex.action{
  name = "compy_image",
  title = "Compy: Read Agent Image",
  args = { offset = "number", index = "number", from = "number?" },
  run = image,
}

rex.action{
  name = "compy_images",
  title = "Compy: List Agent Images",
  args = {},
  run = images,
}
