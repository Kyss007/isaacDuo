-- isaacDuo: a 3DS-style dual-screen layout for dual-screen Android handhelds.
-- Top screen: the vanilla HUD, minus the parts that live on the bottom screen. Minimap, pickup
-- icons, charge bar and pocket item are hidden with blank HUD-only files in resources/ and
-- resources-dlc3/ (tools/make-blank-hud.py); the counter numbers via the HUD font (ds/hudfont.lua);
-- the Found HUD via its option; the active item and trinket icons via REPENTOGON hooks
-- (ds/rgon.lua). Nothing is drawn by this mod.
-- Bottom screen: the isaacDuo Android app, fed over a loopback TCP link (see PROTOCOL.md).
-- Requires --luadebug (for LuaSocket).

local mod = RegisterMod("isaacDuo", 1)
local game = Game()

local Net = include("ds.net")
local Feed = include("ds.feed")
local Rgon = include("ds.rgon")
local HudFont = include("ds.hudfont")

local DEV = false -- dev builds only: enables the remote Lua console (never ship enabled)

Feed.init(Net, mod)
Rgon.hideHud(mod)
HudFont.ensure()
if DEV then DS = { Net = Net, Feed = Feed } end

local inRun = false
local savedFoundHud = nil

-- Found HUD stats are on the bottom screen; the user's setting is restored when leaving the run.
local function enterRun()
    inRun = true
    game:GetHUD():SetVisible(true) -- in case an older version of this mod hid it
    if savedFoundHud == nil then
        savedFoundHud = Options.FoundHUD
        Options.FoundHUD = false
    end
    if EID then EID.isHidden = true end
end

local function leaveRun()
    inRun = false
    if savedFoundHud ~= nil then
        Options.FoundHUD = savedFoundHud
        savedFoundHud = nil
    end
end

Net.onConnect = function()
    Net.send("HELLO\t2")
    Net.send("RGON\t" .. (Rgon.active() and 1 or 0))
    if inRun then Feed.resync() else Net.send("MODE\tmenu") end
end

Net.onLine = function(line)
    if DEV and line:sub(1, 4) == "LUA\t" then
        local fn, err = load(line:sub(5), "=console")
        local ok, res
        if fn then ok, res = pcall(fn) else ok, res = false, err end
        Net.send("LUARES\t" .. (ok and "" or "ERR ") .. tostring(res):gsub("[\r\n]", "\\n"):gsub("\t", " "))
        return
    end
    if inRun then Feed.command(line) end
end

mod:AddCallback(ModCallbacks.MC_POST_GAME_STARTED, function(_, continued)
    if not continued then Feed.resetRun() end
    enterRun()
    Feed.resync()
end)

mod:AddCallback(ModCallbacks.MC_PRE_GAME_EXIT, function()
    leaveRun()
    Net.send("MODE\tmenu")
    Net.pump()
end)

mod:AddCallback(ModCallbacks.MC_POST_NEW_ROOM, function() Feed.onNewRoom() end)
mod:AddCallback(ModCallbacks.MC_POST_NEW_LEVEL, function() Feed.onNewLevel() end)
mod:AddCallback(ModCallbacks.MC_POST_PICKUP_INIT, function() Feed.onPickupInit() end)
mod:AddCallback(ModCallbacks.MC_USE_ITEM, function() Feed.onInventoryEvent() end)
mod:AddCallback(ModCallbacks.MC_USE_CARD, function() Feed.onInventoryEvent() end)
mod:AddCallback(ModCallbacks.MC_USE_PILL, function() Feed.soon() end)

mod:AddCallback(ModCallbacks.MC_POST_UPDATE, function()
    if not inRun then -- e.g. after `luamod` mid-run
        enterRun()
        if Net.connected() then Feed.resync() end
    end
    Feed.onTick()
    Net.pump()
end)

local paused = false
mod:AddCallback(ModCallbacks.MC_POST_RENDER, function()
    local f = Isaac.GetFrameCount()
    if f % 15 ~= 0 then return end
    Net.maintain(f)
    local p = game:IsPaused()
    if p ~= paused then
        paused = p
        Net.send("PAUSE\t" .. (p and 1 or 0))
    end
    if p then Net.pump() end -- POST_UPDATE doesn't run while paused
end)

Net.maintain(Isaac.GetFrameCount())
