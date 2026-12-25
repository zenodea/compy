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
local VERSION = 4
local DEFAULT_BYTES = 256 * 1024
local MAX_BYTES = 1024 * 1024
-- A line still longer than this after its blobs are taken out is left out.
local MAX_LINE = 1024 * 1024
local READ_CHUNK = 256 * 1024
-- Base64 this long or longer is an image or document, sent apart from its line.
local MIN_BLOB = 200
local BLOB_PART = 512 * 1024
local MAX_LISTED_IMAGES = 300
local BLOB = '"data":"([%w+/=]+)"'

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

-- A file matching `pattern` that process `pid` holds open, from lsof, or from /proc where
-- there is no lsof.
local function open_file(pid, pattern)
  pid = tonumber(pid)
  if not pid then return nil end
  for _, line in ipairs(run{ "lsof", "-p", string.format("%d", pid), "-Fn" }) do
    local path = line:match("^n(/.*)$")
    if path and path:match(pattern) then return path end
  end
  for _, line in ipairs(run{ "ls", "-l", "/proc/" .. string.format("%d", pid) .. "/fd" }) do
    local path = line:match(" %-> (/.*)$")
    if path and path:match(pattern) then return path end
  end
  return nil
end

-- Finding a transcript can mean asking the system, which is too slow to do for every read.
-- An answer is kept for a few seconds, which is also how soon a new session is noticed.
local found, FOUND_SECONDS = {}, 4

local function remembered(key, find)
  local now = os.time()
  local hit = found[key]
  if hit and now - hit.at < FOUND_SECONDS then return hit.path end
  local path = find()
  found[key] = { path = path, at = now }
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
  local cwd = session.cwd or fg.cwd or ""
  return dir .. "/projects/" .. claude_project(cwd) .. "/" .. session.sessionId .. ".jsonl", session.sessionId
end

-- Codex: <home>/sessions/<year>/<month>/<day>/rollout-<time>-<id>.jsonl. Nothing names a
-- process's session, so it is the rollout file the process holds open, or failing that the
-- newest one that was started in the pane's folder.
locators.codex = function(fg, home)
  local dir = os.getenv("CODEX_HOME") or (home .. "/.codex")
  local path = remembered("codex:" .. tostring(fg.pid), function()
    local held = open_file(fg.pid, "/rollout%-[^/]*%.jsonl$")
    if held then return held end
    local cwd = fg.cwd
    if type(cwd) ~= "string" or cwd == "" then return nil end
    -- As it is written in the file: JSON escapes backslashes and quotes.
    local needle = '"cwd":"' .. cwd:gsub("\\", "\\\\"):gsub('"', '\\"') .. '"'
    local newest = "ls -t " .. quote(dir) .. "/sessions/*/*/*/rollout-*.jsonl 2>/dev/null | head -n 12"
    for _, candidate in ipairs(run{ "sh", "-c", newest }) do
      local f = io.open(candidate, "rb")
      if f then
        local head = f:read(16384) or ""
        f:close()
        if head:find(needle, 1, true) then return candidate end
      end
    end
    return nil
  end)
  return path, path and base(path)
end

local function session_folder(dir, cwd)
  return dir .. "/--" .. (cwd:gsub("^[/\\]", ""):gsub("[/\\:]", "-")) .. "--"
end

-- Rip writes a .pid beside its active transcript. Never guess by recency: two panes
-- in the same project can have different conversations.
locators.rip = function(fg, home)
  if not tonumber(fg.pid) or type(fg.cwd) ~= "string" or fg.cwd == "" then return nil end
  local folder = session_folder(home .. "/.rip/sessions", fg.cwd)
  local path = remembered("rip:" .. tostring(fg.pid) .. ":" .. folder, function()
    for _, name in ipairs(run{ "ls", "-1", folder }) do
      local stem = name:match("^([%w_%.%-]+)%.pid$")
      if stem and tonumber(read_file(folder .. "/" .. name)) == tonumber(fg.pid) then
        return folder .. "/" .. stem .. ".jsonl"
      end
    end
  end)
  return path, path and base(path)
end

-- Pi: <home>/sessions/--<the folder, with - for each / and :>--/<time>_<id>.jsonl. The
-- session a pane is in is the newest file of its folder.
locators.pi = function(fg, home)
  local dir = (os.getenv("PI_CODING_AGENT_DIR") or (home .. "/.pi/agent")) .. "/sessions"
  local path = remembered("pi:" .. tostring(fg.pid), function()
    local held = open_file(fg.pid, "/sessions/%-%-[^/]*%-%-/[^/]*%.jsonl$")
    if held then return held end
    local cwd = fg.cwd
    if type(cwd) ~= "string" or cwd == "" then return nil end
    local folder = session_folder(dir, cwd)
    local newest = run{ "sh", "-c", "ls -t " .. quote(folder) .. " 2>/dev/null | grep '\\.jsonl$' | head -n 1" }[1]
    return newest and (folder .. "/" .. newest) or nil
  end)
  return path, path and base(path)
end

-- A line with its long base64 blobs replaced by where they are: the line's
-- offset and the blob's place in it, which compy_image takes.
local function tidy(line, offset)
  if #line >= MIN_BLOB and line:find('"data":"', 1, true) then
    local index = 0
    line = line:gsub(BLOB, function(data)
      if #data < MIN_BLOB then return nil end
      index = index + 1
      return '"data":"","compy_blob":{"offset":' .. string.format("%d", offset) .. ',"index":' .. index .. ',"bytes":' .. #data .. '}'
    end)
  end
  -- Claude Code also keeps a copy of each image it read; the chat never needs it.
  if #line >= MIN_BLOB and line:find('"base64":"', 1, true) then
    line = line:gsub('"base64":"([%w+/=]+)"', function(data)
      if #data < MIN_BLOB then return nil end
      return '"base64":""'
    end)
  end
  -- Codex keeps each thought a second time, encrypted, and pictures inside addresses. Neither
  -- is something the chat can show, and both are long.
  if #line >= MIN_BLOB and line:find('"encrypted_content":"', 1, true) then
    line = line:gsub('"encrypted_content":"[%w+/=_%-]*"', '"encrypted_content":""')
  end
  if #line >= MIN_BLOB and line:find('"data:image/', 1, true) then
    line = line:gsub('"data:image/[%w.+%-]+;base64,[%w+/=]*"', '"compy-image"')
  end
  if #line > MAX_LINE then
    -- What kind of record it was, for the app to say something truer than "too large".
    local kind = line:sub(1, 300):match('"type":"([%w_%-]+)"') or ""
    return '{"type":"compy-omitted","bytes":' .. #line .. ',"was":"' .. kind .. '"}'
  end
  return line
end

-- Complete lines from start, until about `budget` bytes. A line still being
-- written (no newline yet) is left for next time.
local function forward(f, start, size, budget)
  local lines, used, pos = {}, 0, start
  local pending = ""
  local pending_at = start
  f:seek("set", start)
  while pos < size and used < budget do
    local chunk = f:read(math.min(READ_CHUNK, size - pos))
    if not chunk or #chunk == 0 then break end
    pos = pos + #chunk
    pending = pending .. chunk
    pending_at = pos - #pending
    local from = 1
    while true do
      local nl = pending:find("\n", from, true)
      if not nl then break end
      local line = tidy(pending:sub(from, nl - 1), pending_at + from - 1)
      lines[#lines + 1] = line
      used = used + #line
      from = nl + 1
      if used >= budget then break end
    end
    pending = pending:sub(from)
    if #pending > 32 * MAX_LINE then
      -- A line too long to keep: skip to its end.
      lines[#lines + 1] = '{"type":"compy-omitted","bytes":' .. #pending .. '}'
      pending = ""
      f:read("*l")
      pos = f:seek("cur")
    end
  end
  return lines, pos - #pending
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
      local lines, first = {}, start + from - 1
      local pos = from
      while pos <= #data do
        local nl = data:find("\n", pos, true)
        if not nl then break end
        lines[#lines + 1] = tidy(data:sub(pos, nl - 1), start + pos - 1)
        pos = nl + 1
      end
      return lines, first, start + pos - 1
    end
    if start == 0 or window >= 64 * MAX_LINE then return {}, stop, stop end
    window = window * 4
  end
end

-- The transcript of the agent in the pane: the open file, or a result saying why not.
local function open_transcript()
  local p = rex.block.call(terminal, "process", {})
  local fg = p and p.foreground
  if not fg then return nil, { version = VERSION, available = false, reason = "no_process" } end
  local agent = agent_of(fg)
  if not agent then return nil, { version = VERSION, available = false, reason = "no_agent" } end
  local path, session = locators[agent](fg, p.home or os.getenv("HOME") or "")
  local f = path and io.open(path, "rb")
  return f, { version = VERSION, available = true, agent = agent, session = session or base(path) or "" }
end

local function transcript(ctx, args)
  local f, info = open_transcript()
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
  f:seek("set", offset)
  local line = f:read("*l")
  if not line then return nil end
  local n = 0
  for data in line:gmatch(BLOB) do
    if #data >= MIN_BLOB then
      n = n + 1
      if n == index then return data end
    end
  end
  return nil
end

-- One part of an image (or other blob) that compy_transcript left out, as base64.
local function image(ctx, args)
  local f, info = open_transcript()
  if not f then return { available = false } end
  local data = blob_at(f, tonumber(args.offset) or 0, tonumber(args.index) or 1)
  f:close()
  if not data then return { available = false } end
  local from = math.max(0, tonumber(args.from) or 0)
  local part = data:sub(from + 1, from + BLOB_PART)
  return { available = true, bytes = #data, from = from, data = part, done = from + #part >= #data }
end

-- Every image in the transcript, newest last: where each is and how big.
local function images(ctx, args)
  local f, info = open_transcript()
  if not f then
    info.images = {}
    return info
  end
  local found, pending, pending_at, pos = {}, "", 0, 0
  while true do
    local chunk = f:read(READ_CHUNK)
    if not chunk or #chunk == 0 then break end
    pending = pending .. chunk
    pos = pos + #chunk
    pending_at = pos - #pending
    local from = 1
    while true do
      local nl = pending:find("\n", from, true)
      if not nl then break end
      local line = pending:sub(from, nl - 1)
      if line:find('"type":"image"', 1, true) then
        local n, at = 0, 1
        while true do
          local s, e, data = line:find(BLOB, at)
          if not s then break end
          if #data >= MIN_BLOB then
            n = n + 1
            -- Only images, not documents: an image block opens just before its data.
            if line:sub(math.max(1, s - 160), s):find('"type":"image"', 1, true) then
              found[#found + 1] = { offset = pending_at + from - 1, index = n, bytes = #data }
            end
          end
          at = e + 1
        end
      end
      from = nl + 1
    end
    pending = pending:sub(from)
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
