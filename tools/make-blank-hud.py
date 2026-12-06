#!/usr/bin/env python3
"""Generate blank stand-ins for the vanilla HUD animation files whose information is on the bottom screen.

Each output keeps only the animation names, frame counts and layer ids of the original (so the game's
SetFrame/Play calls still resolve) but every layer is invisible and points at a 1x1 transparent PNG.
No game art ends up in the mod. Usage: make-blank-hud.py <dir with original anm2s> <mod dir>
"""
import os, re, sys, struct, zlib

# game path (as loaded by isaac-ng.exe)  ->  file name of the original in the source dir
TARGETS = {
    "gfx/ui/hudpickups.anm2": "hudpickups.anm2",      # coin/bomb/key icons
    "gfx/ui/ui_chargebar.anm2": "ui_chargebar.anm2",  # active item charge bar
    "gfx/ui/ui_cardspills.anm2": "ui_cardspills.anm2",# pocket card/pill/rune
    "gfx/ui_CardFronts.anm2": "ui_CardFronts.anm2",   # pocket card front art
    "gfx/ui/minimap1.anm2": "minimap1.anm2",          # minimap + big map
    "gfx/ui/minimap2.anm2": "minimap2.anm2",
    "gfx/ui/minimap_icons.anm2": "minimap_icons.anm2",
    "gfx/ui/mapitemicons.anm2": "mapitemicons.anm2",
}

def blank_png():
    def chunk(t, d): return struct.pack(">I", len(d)) + t + d + struct.pack(">I", zlib.crc32(t + d) & 0xffffffff)
    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", 1, 1, 8, 6, 0, 0, 0))
            + chunk(b"IDAT", zlib.compress(b"\x00\x00\x00\x00\x00")) + chunk(b"IEND", b""))

def blank_anm2(src, sheet_rel):
    layers = sorted({int(i) for i in re.findall(r'<Layer\b[^>]*\bId="(\d+)"', src)}) or [0]
    anims = re.findall(r'<Animation Name="([^"]*)" FrameNum="(\d+)" Loop="(\w+)"', src)
    default = re.search(r'DefaultAnimation="([^"]*)"', src)
    root = ('<Frame XPosition="0" YPosition="0" XScale="100" YScale="100" Delay="{n}" Visible="true" '
            'RedTint="255" GreenTint="255" BlueTint="255" AlphaTint="255" RedOffset="0" GreenOffset="0" '
            'BlueOffset="0" Rotation="0" Interpolated="false"/>')
    out = ['<AnimatedActor>', '\t<Info CreatedBy="isaacDuo" Version="1" Fps="30"/>', '\t<Content>',
           '\t\t<Spritesheets>', f'\t\t\t<Spritesheet Path="{sheet_rel}" Id="0"/>', '\t\t</Spritesheets>', '\t\t<Layers>']
    out += [f'\t\t\t<Layer Name="L{i}" Id="{i}" SpritesheetId="0"/>' for i in layers]
    out += ['\t\t</Layers>', '\t\t<Nulls/>', '\t\t<Events/>', '\t</Content>',
            f'\t<Animations DefaultAnimation="{default.group(1) if default else (anims[0][0] if anims else "")}">']
    for name, frames, loop in anims:
        out += [f'\t\t<Animation Name="{name}" FrameNum="{frames}" Loop="{loop}">',
                '\t\t\t<RootAnimation>' + root.format(n=frames) + '</RootAnimation>', '\t\t\t<LayerAnimations>']
        out += [f'\t\t\t\t<LayerAnimation LayerId="{i}" Visible="false"/>' for i in layers]
        out += ['\t\t\t</LayerAnimations>', '\t\t\t<NullAnimations/>', '\t\t\t<Triggers/>', '\t\t</Animation>']
    out += ['\t</Animations>', '</AnimatedActor>', '']
    return "\n".join(out)

def main(srcdir, moddir):
    for root in ("resources", "resources-dlc3"):  # Repentance files are only overridden from resources-dlc3
        for game_path, name in TARGETS.items():
            src = open(os.path.join(srcdir, name), encoding="utf-8", errors="ignore").read()
            dst = os.path.join(moddir, root, game_path)
            os.makedirs(os.path.dirname(dst), exist_ok=True)
            depth = game_path.count("/") - 1           # path of blank.png relative to the anm2's folder
            sheet = "../" * depth + "ds_blank.png"
            open(dst, "w").write(blank_anm2(src, sheet))
        gfx = os.path.join(moddir, root, "gfx")
        open(os.path.join(gfx, "ds_blank.png"), "wb").write(blank_png())
        open(os.path.join(gfx, "ui", "minimap_questionmark.png"), "wb").write(blank_png())
        # Pocket card/pill/rune on the HUD: the pickups' own anm2 draws its "HUD" animation from this
        # sheet (the floor pickup uses a different layer/sheet), so blanking it only affects the HUD.
        open(os.path.join(gfx, "ui", "ui_cardspills.png"), "wb").write(blank_png())
        # (the HUD counter font can't be overridden from a mod; see mod/ds/hudfont.lua)
    print("ok")

main(*sys.argv[1:])
