-- The HUD's pickup counters (coins/bombs/keys) and pocket item name use the PFTempestaSevenCondensed
-- font. Fonts load before mods, so a mod resources/ override is ignored. REPENTOGON loads files from
-- its resources-repentogon/ folder (next to the running exe = the process' working directory) ahead of
-- the packed archives, so the blank font page goes there. Written once when missing; effective from the
-- next launch. Without REPENTOGON this is a no-op.

local HudFont = {}

local DIR = "resources-repentogon\\font"
local PATH = "resources-repentogon/font/PFTempestaSevenCondensed_0.png"

-- 1x1 fully transparent PNG
local BLANK = "\137PNG\13\10\26\10\0\0\0\13IHDR\0\0\0\1\0\0\0\1\8\6\0\0\0\31\21\196\137\0\0\0\11IDATx\156c`\0\2\0\0\5\0\1z^\171?\0\0\0\0IEND\174B`\130"

function HudFont.ensure()
    if not (REPENTOGON and io and io.open) then return false end
    local f = io.open(PATH, "rb")
    if f then f:close(); return true end
    os.execute('mkdir "' .. DIR .. '" >nul 2>nul')
    f = io.open(PATH, "wb")
    if not f then return false end
    f:write(BLANK)
    f:close()
    return false -- written now, applies next launch
end

return HudFont
