-- REPENTOGON integration (REPENTOGON is installed and started by the official REPENTOGON Launcher,
-- which the isaacDuo app puts into <Isaac>/REPENTOGONLauncher; works for Repentance and Repentance+).
-- Vanilla Lua can't skip individual HUD parts; REPENTOGON can. Everything here is a no-op without it.

local Rgon = {}

function Rgon.active() return REPENTOGON ~= nil end

-- Hide the HUD parts that are shown on the bottom screen and have no HUD-only art to blank out.
function Rgon.hideHud(mod)
    if not REPENTOGON then return end
    mod:AddCallback(ModCallbacks.MC_PRE_PLAYERHUD_RENDER_ACTIVE_ITEM, function(_, player, slot)
        if slot == ActiveSlot.SLOT_PRIMARY or slot == ActiveSlot.SLOT_SECONDARY
            or slot == ActiveSlot.SLOT_POCKET then return true end
    end)
    mod:AddCallback(ModCallbacks.MC_PRE_PLAYERHUD_TRINKET_RENDER, function() return true end) -- both slots
end

return Rgon
