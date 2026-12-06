#!/usr/bin/env python3
"""Syntax-check Lua files with the real Lua C parser (liblua5.4; the game uses 5.3, same syntax here)."""
import ctypes, sys
lib = ctypes.CDLL("liblua5.4.so.0")
lib.luaL_newstate.restype = ctypes.c_void_p
lib.luaL_loadfilex.argtypes = [ctypes.c_void_p, ctypes.c_char_p, ctypes.c_char_p]
lib.lua_tolstring.argtypes = [ctypes.c_void_p, ctypes.c_int, ctypes.c_void_p]
lib.lua_tolstring.restype = ctypes.c_char_p
bad = 0
for path in sys.argv[1:]:
    L = lib.luaL_newstate()
    if lib.luaL_loadfilex(L, path.encode(), None) != 0:
        print("FAIL", lib.lua_tolstring(L, -1, None).decode()); bad += 1
    else:
        print("ok  ", path)
sys.exit(1 if bad else 0)
