// A complete instant mod in Shard AI's reply format: one description file and
// its textures. It is the worked example in the model's instructions, the sample
// shown in the app, and a test fixture. The jar built from it has been run on a
// real Minecraft server; if you change it, run the tests.

export const INSTANT_EXAMPLE_IDEA =
  'A storm crystal ore that drops storm shards, and a storm staff crafted from them that calls lightning where I look.';

export const INSTANT_EXAMPLE_REPLY = String.raw`@@@ MOD
id: storm_crystal
name: Storm Crystal
description: Mine storm ore for shards and craft a staff that calls lightning where you look.
@@@ FILE mod.json
{
  "items": [
    { "id": "storm_shard", "name": "Storm Shard" },
    {
      "id": "storm_staff",
      "name": "Storm Staff",
      "handheld": true,
      "durability": 128,
      "use_durability": 1,
      "cooldown": 60,
      "rarity": "rare",
      "tooltip": ["Right-click to call lightning where you look"],
      "on_use": [
        {
          "action": "lightning",
          "at": "look",
          "range": 48,
          "miss": [
            { "action": "message", "style": "actionbar", "text": "Nothing in range to strike" },
            { "action": "stop" }
          ]
        },
        { "action": "sound", "sound": "minecraft:item.trident.thunder" }
      ]
    }
  ],
  "blocks": [
    {
      "id": "storm_ore",
      "name": "Storm Ore",
      "hardness": 3,
      "tool": "pickaxe",
      "tier": "iron",
      "xp": [2, 5],
      "drops": { "item": "storm_shard", "min": 1, "max": 2 }
    }
  ],
  "recipes": [
    { "shaped": [" SS", " /S", "/  "], "key": { "S": "storm_shard", "/": "minecraft:stick" }, "result": "storm_staff" }
  ],
  "ores": [
    { "block": "storm_ore", "size": 5, "per_chunk": 8, "min_y": -32, "max_y": 48 }
  ],
  "hud": [
    { "text": "Storm Staff", "anchor": "above_hotbar", "color": "#8fd3ff", "background": false, "if": { "holding": "storm_staff" } }
  ]
}
@@@ TEXTURE textures/item/storm_shard.png
. = transparent
a = #1b3a6b
b = #3f7fd9
c = #8fd3ff
d = #e8fbff
---
................
..........aa....
.........acda...
........acdca...
.......acdcba...
......acdcbba...
.....acdcbba....
....acdcbba.....
...acdcbba......
...acccba.......
..acbbba........
..abbba.........
..abba..........
...aa...........
................
................
@@@ TEXTURE textures/item/storm_staff.png
. = transparent
k = #2b1d0e
w = #6b4423
l = #9c6b3a
a = #1b3a6b
b = #3f7fd9
c = #8fd3ff
d = #e8fbff
y = #ffe066
---
.............y..
..........aa....
.........acda.y.
........acdcba..
........adccba..
........acbbba..
.......kwaaaa...
......kwl.......
.....kwl........
....kwl.........
...kwl..........
..kwl...........
.kwl............
.kk.............
................
................
@@@ TEXTURE textures/block/storm_ore.png
s = #7d7d7d
t = #8f8f8f
u = #6a6a6a
a = #1b3a6b
b = #3f7fd9
c = #8fd3ff
---
sstsssusstssstss
stssbcssssusssts
ssuabbcsstsssuss
tsssabssssbcssss
ssssssstsabbcsts
sussstsssuabssss
sstssssussssstss
ssbcssstsssssssu
sabbcsssssstssss
ssabssusssbcssts
tsssssssssabbcss
ssstsbcsstsabsss
sussabbcssssssus
ssssuabsssstssss
stssssssusssssts
sssstsssssssusss
@@@ TEXTURE icon.png
n = #101a33
m = #18274d
a = #1b3a6b
b = #3f7fd9
c = #8fd3ff
d = #e8fbff
y = #ffe066
---
nnnnnnnnnnnnnnnn
nmmmmmmmmmmyymmn
nmmmmmmmmaaymmmn
nmmmmmmmacdammmn
nmmmmmmacdcammmn
nmmmmmacdcbammmn
nmmmmacdcbbammmn
nmmmacdcbbammmmn
nmmacdcbbammmmmn
nmmacccbammmmmmn
nmacbbbammmmmmmn
nmabbbammmymmmmn
nmabbammmyymmmmn
nmmaammmmymmmmmn
nmmmmmmmmmmmmmmn
nnnnnnnnnnnnnnnn
@@@ NOTES
**Find it:** Storm Ore generates underground in the Overworld between Y -32 and Y 48. Mine it with an iron pickaxe or better to get Storm Shards.

**Craft it:** Storm Staff = 3 Storm Shards in the top-right corner over 2 sticks on the diagonal.

**Use it:** Hold the staff and right-click to strike lightning on the block you are looking at (up to 48 blocks away). It has a 3 second cooldown and 128 uses.

In creative mode everything is in the Storm Crystal tab.
@@@ END
`;
