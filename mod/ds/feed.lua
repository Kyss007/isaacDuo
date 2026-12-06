-- Bottom-screen feed: watches game state with a small, constant amount of work per tick and
-- sends only what changed as tab-separated lines (see PROTOCOL.md).

local Feed = {}
local game = Game()
local Net, mod -- set in Feed.init

local SEP = "\t"
local function clean(s)
    s = tostring(s or "")
    return (s:gsub("[\t\r\n]", " "))
end

local function basename(path)
    return tostring(path or ""):match("([^/\\]+)$") or ""
end

-- Localised item text: Repentance+ stores some names as "#KEY" string-table references.
local function text(raw, category)
    raw = tostring(raw or "")
    if raw:sub(1, 1) ~= "#" then return raw end
    if Isaac.GetString then
        local ok, s = pcall(Isaac.GetString, category, raw:sub(2))
        if ok and s and s ~= "" and s ~= "StringTable::InvalidKey" then return s end
    end
    if raw:find("_DESCRIPTION$") then return "" end -- quotes aren't reachable without a string table
    local s = raw:sub(2):gsub("_NAME$", ""):gsub("_", " "):lower()
    return (s:gsub("(%a)([%w']*)", function(a, b) return a:upper() .. b end))
end

-------------------------------------------------------------------------------
-- Change detection: send(key, ...) only transmits when the fields differ from last time.
-------------------------------------------------------------------------------
local last = {}
local function send(key, ...)
    local n = select("#", ...)
    local prev = last[key]
    local changed = (prev == nil) or (prev.n ~= n)
    if not changed then
        for i = 1, n do
            if prev[i] ~= (select(i, ...)) then changed = true; break end
        end
    end
    if not changed then return end
    local rec = { n = n, ... }
    last[key] = rec
    local parts = { key }
    for i = 1, n do parts[i + 1] = clean(rec[i]) end
    Net.send(table.concat(parts, SEP))
end

-- Item/trinket definitions are sent once per connection; later lines only carry ids.
local sentDef = {}
local cfg = Isaac.GetItemConfig()
local function defCollectible(id)
    if id <= 0 or sentDef["C" .. id] then return end
    sentDef["C" .. id] = true
    local it = cfg:GetCollectible(id)
    if not it then return end
    Net.send(table.concat({ "DEFC", id, clean(text(it.Name, "Items")), clean(basename(it.GfxFileName)),
        it.Quality or 0, it.MaxCharges or 0, it.Type == ItemType.ITEM_ACTIVE and 1 or 0 }, SEP))
end
local function defTrinket(id)
    id = id & ~TrinketType.TRINKET_GOLDEN_FLAG
    if id <= 0 or sentDef["T" .. id] then return end
    sentDef["T" .. id] = true
    local it = cfg:GetTrinket(id)
    if not it then return end
    Net.send(table.concat({ "DEFT", id, clean(text(it.Name, "Items")), clean(basename(it.GfxFileName)) }, SEP))
end

-------------------------------------------------------------------------------
-- Probes (each one cheap; the scheduler runs one per tick)
-------------------------------------------------------------------------------
local function r2(v) return math.floor(v * 100 + 0.5) / 100 end

local function probePickups(p)
    send("PICK", p:GetNumCoins(), p:GetNumBombs(), p:GetNumKeys(),
        p:HasGoldenKey() and 1 or 0, p:HasGoldenBomb() and 1 or 0)
end

local function probeStats(p)
    local level, room = game:GetLevel(), game:GetRoom()
    local total = math.max(0, math.min(1, room:GetDevilRoomChance()))
    local angelShare = math.max(0, math.min(1, level:GetAngelRoomChance()))
    -- Planetarium chance needs REPENTOGON (Level:GetPlanetariumChance); -1 = unknown (hidden in the app)
    local planet = -1
    if level.GetPlanetariumChance then
        local ok, v = pcall(level.GetPlanetariumChance, level)
        if ok and v then planet = r2(math.max(0, math.min(1, v)) * 100) end
    end
    send("STAT", r2(p.MoveSpeed), r2(30 / (p.MaxFireDelay + 1)), r2(p.Damage), r2(p.TearRange / 40),
        r2(p.ShotSpeed), r2(p.Luck), r2(total * (1 - angelShare) * 100), r2(total * angelShare * 100), planet)
end

local function probeActive(p)
    local id = p:GetActiveItem(ActiveSlot.SLOT_PRIMARY)
    defCollectible(id)
    send("ACT", id, p:GetActiveCharge(ActiveSlot.SLOT_PRIMARY), p:GetBatteryCharge(ActiveSlot.SLOT_PRIMARY))
    local id2 = p:GetActiveItem(ActiveSlot.SLOT_SECONDARY) -- Schoolbag
    defCollectible(id2)
    send("ACT2", id2, p:GetActiveCharge(ActiveSlot.SLOT_SECONDARY), p:GetBatteryCharge(ActiveSlot.SLOT_SECONDARY))
end

local function probePocket(p)
    local card, pill = p:GetCard(0), p:GetPill(0)
    if card > 0 then
        local c = cfg:GetCard(card)
        send("POCK", "card", card, c and text(c.Name, "PocketItems") or "")
    elseif pill > 0 then
        local pool = game:GetItemPool()
        local name = "???"
        if pool:IsPillIdentified(pill) then
            local e = cfg:GetPillEffect(pool:GetPillEffect(pill, p))
            name = e and text(e.Name, "PocketItems") or name
        end
        send("POCK", "pill", pill, name)
    else
        local pa = p:GetActiveItem(ActiveSlot.SLOT_POCKET)
        if pa > 0 then defCollectible(pa) end
        send("POCK", pa > 0 and "active" or "none", pa, "")
    end
end

local function probeTrinkets(p)
    local t0, t1 = p:GetTrinket(0), p:GetTrinket(1)
    defTrinket(t0); defTrinket(t1)
    send("TRNK", t0, t1)
end

local function probeLevel()
    local level = game:GetLevel()
    send("FLOOR", level:GetName(), level:GetCurses())
    send("TIME", game:GetFrameCount() // 30)
end

-------------------------------------------------------------------------------
-- Nearest describable pickup (only while the room has any)
-------------------------------------------------------------------------------
local DESCRIBABLE = {
    [PickupVariant.PICKUP_COLLECTIBLE] = "c", [PickupVariant.PICKUP_TRINKET] = "t",
    [PickupVariant.PICKUP_TAROTCARD] = "k", [PickupVariant.PICKUP_PILL] = "p",
}
local roomMayHaveDesc = true
local lastPX, lastPY = -1e9, -1e9
local descSeed = nil

local function eidText(ent)
    if not (EID and EID.getDescriptionObjByEntity) then return nil end
    local ok, d = pcall(EID.getDescriptionObjByEntity, EID, ent)
    if ok and d and d.Description then return d end
end

local function describe(p, e)
    local kind, id = DESCRIBABLE[e.Variant], e.SubType
    local blind = (game:GetLevel():GetCurses() & LevelCurse.CURSE_OF_BLIND) ~= 0
    if kind == "c" and blind then
        return send("DESC", "c", 0, "???", "", -1, "")
    end
    local eid = eidText(e)
    local name, desc, quality = "", "", -1
    if kind == "c" then
        defCollectible(id)
        local it = cfg:GetCollectible(id)
        name, desc, quality = it and text(it.Name, "Items") or "", it and text(it.Description, "Items") or "", it and it.Quality or -1
    elseif kind == "t" then
        defTrinket(id)
        local it = cfg:GetTrinket(id & ~TrinketType.TRINKET_GOLDEN_FLAG)
        name, desc = it and text(it.Name, "Items") or "", it and text(it.Description, "Items") or ""
    elseif kind == "k" then
        local c = cfg:GetCard(id)
        name, desc = c and text(c.Name, "PocketItems") or "", c and text(c.Description, "PocketItems") or ""
    else
        local pool = game:GetItemPool()
        if pool:IsPillIdentified(id) then
            local pe = cfg:GetPillEffect(pool:GetPillEffect(id, p))
            name = pe and text(pe.Name, "PocketItems") or "Pill"
        else
            name = "???"
        end
    end
    if eid then
        name = eid.Name or name
        desc = eid.Description
        quality = eid.Quality or quality
    end
    send("DESC", kind, id, name, eid and "eid" or "", quality, desc)
end

local function probeDesc(p)
    if not roomMayHaveDesc then return end
    local pos = p.Position
    if math.abs(pos.X - lastPX) < 4 and math.abs(pos.Y - lastPY) < 4 then return end
    lastPX, lastPY = pos.X, pos.Y
    local best, bestD, any = nil, 175 * 175, false
    local list = Isaac.FindByType(EntityType.ENTITY_PICKUP, -1, -1, false, false)
    for i = 1, #list do
        local e = list[i]
        if DESCRIBABLE[e.Variant] and e.SubType > 0 then
            any = true
            local d = pos:DistanceSquared(e.Position)
            if d < bestD then best, bestD = e, d end
        end
    end
    roomMayHaveDesc = any
    if not best then descSeed = nil; return send("DESC", "none") end
    if best.InitSeed == descSeed then return end
    descSeed = best.InitSeed
    describe(p, best)
end

-------------------------------------------------------------------------------
-- Incremental jobs: minimap rooms and owned passive items, a few entries per tick
-------------------------------------------------------------------------------
local mapJob = nil
local function startMap() mapJob = { i = 0, rooms = {}, n = 0 } end
local function stepMap()
    local level = game:GetLevel()
    local rooms = level:GetRooms()
    local job = mapJob
    if job.i == 0 and (level:GetCurses() & LevelCurse.CURSE_OF_THE_LOST) ~= 0 then
        mapJob = nil
        return send("MAP", 1, -1, "")
    end
    local stop = math.min(job.i + 8, rooms.Size)
    for i = job.i, stop - 1 do
        local d = rooms:Get(i)
        if d and d.Data and d.DisplayFlags ~= 0 then
            job.n = job.n + 1
            job.rooms[job.n] = d.SafeGridIndex .. ":" .. d.Data.Shape .. ":" .. d.Data.Type .. ":"
                .. d.DisplayFlags .. ":" .. (d.VisitedCount > 0 and 1 or 0)
        end
    end
    job.i = stop
    if stop >= rooms.Size then
        mapJob = nil
        send("MAP", 0, level:GetCurrentRoomDesc().SafeGridIndex, table.concat(job.rooms, ","))
    end
end

local order = {}      -- acquisition order (passives only)
local itemJob = nil
local lastCount = -1
local maxItemId = nil
local function isListed(id)
    local it = cfg:GetCollectible(id)
    return it and not it.Hidden and it.Type ~= ItemType.ITEM_ACTIVE
end
local function startItems() itemJob = { i = 1, found = {} } end
local function stepItems(p)
    maxItemId = maxItemId or (cfg:GetCollectibles().Size - 1)
    local job = itemJob
    local stop = math.min(job.i + 47, maxItemId)
    for id = job.i, stop do
        if p:HasCollectible(id, true) then job.found[id] = true end
    end
    job.i = stop + 1
    if job.i <= maxItemId then return end
    itemJob = nil
    local newOrder, inOrder = {}, {}
    for _, id in ipairs(order) do
        if job.found[id] and not inOrder[id] then newOrder[#newOrder + 1] = id; inOrder[id] = true end
    end
    for id = 1, maxItemId do
        if job.found[id] and not inOrder[id] and isListed(id) then newOrder[#newOrder + 1] = id end
    end
    order = newOrder
    for _, id in ipairs(order) do defCollectible(id) end
    send("ITEMS", table.concat(order, ","))
end

-------------------------------------------------------------------------------
-- The item being picked up (held overhead) goes into the pickup order right away
-------------------------------------------------------------------------------
local queuedId = nil
local function probeQueue(p)
    if p:IsItemQueueEmpty() then queuedId = nil; return end
    local it = p.QueuedItem.Item
    if not it then return end
    local key = (it:IsTrinket() and "T" or "C") .. it.ID
    if key == queuedId then return end
    queuedId = key
    if not it:IsTrinket() and it.Type ~= ItemType.ITEM_ACTIVE and not it.Hidden then
        local seen = false
        for _, o in ipairs(order) do if o == it.ID then seen = true; break end end
        if not seen then order[#order + 1] = it.ID end
    end
end

-------------------------------------------------------------------------------
-- Touch commands. "use" presses the real button for one tick so the game handles
-- charges, special items and pocket actives itself; "drop" uses the drop API.
-------------------------------------------------------------------------------
local inject = nil -- { action, ticks, triggered }
local function onInput(_, ent, hook, action)
    local j = inject
    if not j or action ~= j.action then return end
    if hook == InputHook.IS_ACTION_PRESSED then return true end
    if hook == InputHook.IS_ACTION_TRIGGERED and not j.triggered then
        if ent and ent.Type == EntityType.ENTITY_PLAYER then j.triggered = true end
        return true
    end
end

local function press(action)
    if inject then return end
    inject = { action = action, ticks = 2, triggered = false }
    mod:AddCallback(ModCallbacks.MC_INPUT_ACTION, onInput)
end

local function tickInject()
    if not inject then return end
    inject.ticks = inject.ticks - 1
    if inject.ticks <= 0 then
        inject = nil
        mod:RemoveCallback(ModCallbacks.MC_INPUT_ACTION, onInput)
    end
end

function Feed.command(cmd)
    if game:IsPaused() then return end
    local p = Isaac.GetPlayer(0)
    if not p then return end
    if cmd == "use_active" then
        press(ButtonAction.ACTION_ITEM)
    elseif cmd == "use_pocket" then
        press(ButtonAction.ACTION_PILLCARD)
    elseif cmd == "drop_pocket" then
        if p:GetCard(0) > 0 or p:GetPill(0) > 0 then p:DropPocketItem(0, p.Position) end
    elseif cmd == "swap_active" then
        if p:GetActiveItem(ActiveSlot.SLOT_SECONDARY) > 0 then p:SwapActiveItems() end
    elseif cmd == "drop_trinket" then
        if p:GetTrinket(0) > 0 then p:DropTrinket(p.Position, false) end
    elseif cmd == "drop_trinket1" then
        -- second trinket (Mom's Purse / Belly Button): remove it and drop it as a pickup at the player
        local id = p:GetTrinket(1)
        if id > 0 and p:TryRemoveTrinket(id) then
            local e = Isaac.Spawn(EntityType.ENTITY_PICKUP, PickupVariant.PICKUP_TRINKET, id,
                Isaac.GetFreeNearPosition(p.Position, 20), Vector(0, 0), p)
            local pk = e:ToPickup()
            if pk then pk.Wait = 30 end -- like a normal drop: not picked straight back up
        end
    else
        return
    end
    Feed.soon()
end

-------------------------------------------------------------------------------
-- Scheduler
-------------------------------------------------------------------------------
local tick = 0
local rotation = { probePickups, probeActive, probePocket, probeTrinkets, probeStats, probeDesc }

-- Re-check inventory-ish probes on the next ticks (after a command or event).
local soon = 0
function Feed.soon() soon = 3 end

function Feed.onTick()
    local p = Isaac.GetPlayer(0)
    if not p then return end
    tick = tick + 1
    tickInject()
    if not Net.connected() then return end
    probeQueue(p)

    if soon > 0 then
        soon = soon - 1
        probeActive(p); probePocket(p); probeTrinkets(p)
    end
    rotation[tick % #rotation + 1](p)
    if tick % 30 == 0 then probeLevel() end

    if mapJob then stepMap() end
    if itemJob then
        stepItems(p)
    elseif tick % 10 == 5 then
        local c = p:GetCollectibleCount()
        if c ~= lastCount then lastCount = c; startItems() end
    end
end

-- Events
function Feed.onNewRoom()
    roomMayHaveDesc, lastPX, descSeed = true, -1e9, nil
    startMap()
end
function Feed.onNewLevel() probeLevel() end
function Feed.onPickupInit() roomMayHaveDesc = true; lastPX = -1e9 end
function Feed.onInventoryEvent() startMap(); startItems(); Feed.soon() end

-- EID's live color and inline-icon tables, so the app renders descriptions exactly like EID does.
-- Colors: name=RRGGBB (animated ones are sampled once). Icons: only those drawn from EID's default
-- inline sheet (eid_inline_icons.anm2): name=animation:frame:width:height:leftOffset:topOffset.
local function sendEidTables()
    if not EID then return end
    local cols = {}
    for name, v in pairs(EID.InlineColors or {}) do
        local c = v
        if type(v) == "function" then
            local ok, r = pcall(v, EID)
            c = ok and r or nil
        end
        if c and c.Red then
            local function h(x) return math.floor(math.max(0, math.min(1, x)) * 255 + 0.5) end
            cols[#cols + 1] = string.format("%s=%02X%02X%02X", name, h(c.Red), h(c.Green), h(c.Blue))
        end
    end
    Net.send("EIDCOL" .. SEP .. table.concat(cols, ","))
    local icons = {}
    for name, e in pairs(EID.InlineIcons or {}) do
        if type(e) == "table" and type(e[1]) == "string" and type(e[2]) == "number" and e[7] == nil
            and not name:find("[,=:]") then
            icons[#icons + 1] = string.format("%s=%s:%d:%d:%d:%d:%d", name, e[1], e[2],
                e[3] or 0, e[4] or 0, e[5] or 0, e[6] or 0)
        end
    end
    Net.send("EIDICO" .. SEP .. table.concat(icons, ","))
end

-- Everything is re-sent after (re)connecting or starting a run.
function Feed.resync(seed)
    last, sentDef = {}, {}
    lastCount = -1
    descSeed, lastPX = nil, -1e9
    roomMayHaveDesc = true
    Net.send("MODE" .. SEP .. "game")
    sendEidTables()
    Net.send("SEED" .. SEP .. clean(seed or game:GetSeeds():GetStartSeedString()))
    probeLevel()
    startMap(); startItems(); Feed.soon()
end

function Feed.resetRun()
    order = {}
    queuedId = nil
end

function Feed.init(net, m)
    Net, mod = net, m
end

return Feed
