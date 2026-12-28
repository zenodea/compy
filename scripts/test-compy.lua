-- Run from the repository root with `lua scripts/test-compy.lua` (or luajit).
-- Simulate Rex, the agent's file descriptors and a shared project, never a real home.
local actions, files = {}, {}
local ctx = { block_id = "block:selected" }
local fg = { name = "rip", pid = 42, cwd = "/work" }
local lsof, proc, names, newest = "", "", "", ""
local claude = { pid = 42, sessionId = "session-42" }
rex = {
  action = function(action) actions[action.name] = action.run end,
  block = { call = function() return { foreground = fg, home = "/home" } end },
  json = { encode = function(line)
    -- Rex escapes HTML-sensitive characters even inside JSON strings.
    return '"' .. line:gsub('<', '\\u003c'):gsub('"', '\\"') .. '"'
  end, decode = function(line)
    if line == "metadata" then return claude end
    return { type = "session", id = line:match('^%{"type":"session","id":"([^"]+)"') }
  end },
  exec = function(argv)
    if argv[1] == "lsof" and argv[4] == "42" then return { stdout = lsof } end
    if argv[3] == "/proc/42/fd" then return { stdout = proc } end
    if argv[2] == "-1" then return { stdout = names } end
    if argv[1] == "sh" then return { stdout = newest } end
  end,
}
dofile("rex/compy.lua")
os.getenv = function() return nil end
io.open = function(path)
  if not files[path] then return nil end
  local f = assert(io.tmpfile())
  f:write(files[path])
  f:seek("set", 0)
  return f
end

local function read(expected, action)
  local r = actions[action or "compy_transcript"](ctx, { offset = 0, index = 1 })
  assert(r.version == 7 and r.block_id == ctx.block_id and r.agent == fg.name)
  if expected then
    assert(r.available and r.session == expected, "expected " .. expected .. ", got " .. tostring(r.session))
  else
    assert(not r.available and r.reason == "no_session" and r.session == "")
    assert(not r.lines and not r.data and not (r.images and r.images[1]))
  end
  return r
end

local rip = "/home/.rip/sessions/--work--/"
local a, b = rip .. "a.1.jsonl", rip .. "b.jsonl"
local image = string.rep("A", 240)
local header = '{"type":"session","id":"test"}\n'
files[a] = header .. '{"type":"image","data":"' .. image .. '"}\n'
files[b] = header .. "other\n"
files[rip .. "a.1.pid"], files[rip .. "b.pid"] = "42", "43"
names = "b.pid\na.1.pid\n"
-- Even a single matching .pid can be from a crashed process that had this PID.
read(nil)
files[rip .. "b.pid"] = "42"
read(nil)
read(nil, "compy_images")
read(nil, "compy_image")

-- Open files disambiguate stale markers. The same process switches immediately.
local function fd(path) return "f4\nau\nn" .. path .. "\n" end
lsof = fd(a) .. fd("/home/.rip/subagent-sessions/project/--work--/worker.jsonl")
assert(read(a .. "#test").lines[2]:find("compy_blob"))
assert(read(a .. "#test", "compy_images").images[1].bytes == #image)
assert(actions.compy_image(ctx, {offset = #header, index = 1}).data == image)

-- A page containing a multi-megabyte photo must still load. Ignore invalid data,
-- count non-image blobs, and keep the gallery's index and offset usable for reads.
local big = string.rep('aB9/', 600000)
local prefix = header .. 'older\n'
local previous = files[a]
files[a] = prefix .. '[{"data":"' .. image .. '!"},{"data":"' .. image .. '"},{"type":"image","data":"' .. big .. '"}]\n'
local lines = actions.compy_transcript(ctx, {before = #files[a]}).lines
local line = lines[#lines]
assert(line:find('"data":"' .. image .. '!"', 1, true) and line:find('"index":2,"bytes":2400000', 1, true))
local photo = read(a .. '#test', 'compy_images').images[1]
assert(photo.index == 2 and photo.offset == #prefix and photo.bytes == #big)
local tail = actions.compy_image(ctx, {offset = photo.offset, index = photo.index, from = #big - 99})
assert(tail.done and tail.data == big:sub(-99))
files[a] = header .. '{"base64":"' .. big .. '","encrypted_content":"' .. big .. '-_","url":"data:image/png;base64,' .. big .. '"}\n'
local cleaned = read(a .. '#test').lines
assert(cleaned[#cleaned] == '{"base64":"","encrypted_content":"","url":"compy-image"}')
-- A small raw page can exceed Rex's 1 MiB limit after JSON escaping. Both
-- directions must preserve all records and file offsets across page boundaries.
local records = {}
for i = 1, 4 do records[i] = '{"id":' .. i .. ',"text":"' .. string.rep('<', 65000) .. '"}' end
files[a] = header .. table.concat(records, '\n') .. '\n'
local front, back = #header, #files[a]
for i = 1, 4 do
  local page = actions.compy_transcript(ctx, {after = front})
  assert(#page.lines == 1 and page.lines[1] == records[i] and page.start == front)
  front = page.stop
  page = actions.compy_transcript(ctx, {before = back})
  assert(#page.lines == 1 and page.lines[1] == records[5-i] and page.stop == back)
  back = page.start
end
assert(front == #files[a] and back == #header)
files[a] = header .. '{"text":"' .. string.rep('<', 190000) .. '"}\nnext\n'
local skipped = actions.compy_transcript(ctx, {after = #header})
assert(skipped.lines[1]:find('compy-omitted', 1, true) and skipped.lines[2] == 'next' and skipped.stop == #files[a])
-- A record larger than 32 MiB used to show two images in history but none live.
local half = string.rep('A', 16 * 1024 * 1024)
local pair = '{"type":"image","data":"' .. half .. '"}'
files[a] = header .. '[' .. pair .. ',' .. pair .. ']\n'
assert(#read(a .. '#test', 'compy_images').images == 2)
local pairLine = actions.compy_transcript(ctx, {after = #header}).lines[1]
local history = read(a .. '#test').lines
assert(history[#history] == pairLine and pairLine:find('"index":2', 1, true))
assert(actions.compy_image(ctx, {offset = #header, index = 2, from = #half - 3}).data == 'AAA')
files[a] = header .. string.rep('x', 64 * 1024 * 1024 + 2)
assert(actions.compy_transcript(ctx, {after = #header}).stop == #header)
assert(read(a .. '#test').stop == #header)
files[a] = files[a] .. 'tail\nreal\n'
local finished = actions.compy_transcript(ctx, {after = #header})
assert(#finished.lines == 2 and finished.lines[1]:find('compy-omitted', 1, true) and finished.lines[2] == 'real')
local largeHistory = actions.compy_transcript(ctx, {before = #files[a] - 5})
assert(largeHistory.start == #header and largeHistory.lines[1] == finished.lines[1])
files[a] = previous
lsof = fd(b)
assert(read(b .. "#test").lines[2] == "other")
lsof = fd(a) .. fd(b)
read(nil)
files[rip .. "b.pid"] = "43"
lsof = fd(b)
read(nil)

for _, agent in ipairs({ "pi", "codex" }) do
  fg.name = agent
  local prefix = agent == "pi" and "/home/.pi/agent/sessions/--work--/" or "/home/.codex/sessions/2026/12/27/rollout-"
  local mine, other = prefix .. "mine.jsonl", prefix .. "other.jsonl"
  files[mine], files[other] = header .. "mine\n", '{"cwd":"/work"}\n'
  newest = agent == "pi" and "other.jsonl" or other
  lsof = "f5\nar\nn" .. other .. "\n"
  read(nil)
  lsof = lsof .. fd(mine)
  assert(read(mine .. "#test").lines[2] == "mine")
  lsof = lsof .. fd(other)
  read(nil)
  lsof, proc = "", "lr-x------ 3 -> " .. other .. "\nl-wx------ 4 -> " .. mine
  read(mine .. "#test")
  proc = ""
  read(nil)
end

-- A custom filename is not a unique session ID, even within one folder.
fg.name = "pi"
for _, folder in ipairs({ "work", "other" }) do
  local path = "/home/.pi/agent/sessions/--" .. folder .. "--/test.jsonl"
  lsof = fd(path)
  for _, id in ipairs({ "a.1", "new" }) do
    files[path] = '{"type":"session","id":"' .. id .. '"}\n'
    read(path .. "#" .. id)
    files[path] = '{"type":"session","id":"' .. id .. '","extra":"' .. string.rep('x', 17000) .. '"}\n'
    read(path .. "#" .. id)
  end
  files[path] = '{"type":"session","id":"partial"'
  read(nil)
  files[path] = '{"type":"session","id":"huge","extra":"' .. string.rep('x', 262144) .. '"}\n'
  read(nil)
end

fg.name = "claude"
files["/home/.claude/sessions/42.json"] = "metadata"
-- Known session, before its first message.
assert(read("/home/.claude/projects/-work/session-42.jsonl#session-42").size == 0)
claude.pid = 43
read(nil)
assert(actions.compy_transcript({}, {}).reason == "no_block")
