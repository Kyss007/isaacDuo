-- Loopback TCP link to the isaacDuo Android app (uses the LuaSocket that ships with Isaac).
-- One connection, line-based protocol, at most one send() syscall per game tick.
-- When Isaac's process dies the OS closes the socket, which is how the app knows to close.

local Net = {}

local HOST, PORT = "127.0.0.1", 19832
local RETRY_FRAMES = 120 -- render frames between connect attempts (~2s)

local okSocket, socket = pcall(require, "socket")
local sock = nil
local queue, queueN = {}, 0
local pending = nil       -- unsent tail of the last flush
local rxPartial = ""
local nextAttempt = 0

Net.onConnect = nil       -- function() called right after (re)connecting
Net.onLine = nil          -- function(line) for each received line

function Net.available() return okSocket end
function Net.connected() return sock ~= nil end

local function drop()
    if sock then pcall(sock.close, sock) end
    sock, pending, rxPartial = nil, nil, ""
    queue, queueN = {}, 0
end

-- Cheap to call every frame: does nothing unless disconnected and the retry timer elapsed.
function Net.maintain(frame)
    if sock or not okSocket or frame < nextAttempt then return end
    nextAttempt = frame + RETRY_FRAMES
    local s = socket.tcp()
    if not s then return end
    s:settimeout(0.05) -- loopback: refused or accepted immediately
    if s:connect(HOST, PORT) then
        s:settimeout(0)
        s:setoption("tcp-nodelay", true)
        sock = s
        if Net.onConnect then Net.onConnect() end
    else
        s:close()
    end
end

function Net.send(line)
    if not sock then return end
    queueN = queueN + 1
    queue[queueN] = line
end

-- Called once per game tick: one send for everything queued, then drain incoming lines.
function Net.pump()
    if not sock then return end
    if queueN > 0 or pending then
        local data = table.concat(queue, "\n", 1, queueN)
        if queueN > 0 then data = data .. "\n" end
        if pending then data = pending .. data end
        queue, queueN = {}, 0
        local last, err, partialLast = sock:send(data)
        if last then
            pending = nil
        elseif err == "timeout" then
            pending = data:sub((partialLast or 0) + 1)
        else
            drop(); return
        end
    end
    for _ = 1, 8 do
        local line, err, partial = sock:receive("*l", rxPartial)
        if line then
            rxPartial = ""
            if Net.onLine then Net.onLine(line) end
        else
            if err == "timeout" then
                rxPartial = partial or ""
            else
                drop()
            end
            return
        end
    end
end

return Net
