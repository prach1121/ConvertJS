# Convert.JS (Minecraft 26.4.x, Fabric, client side)

Wiki: https://craftcloudnet.com/convertjs.html

Licensed under Apache 2.0, see LICENSE.

## Build the mod (once)
Needs JDK 25. In this folder run `.\gradlew.bat build` (Windows) or `./gradlew build`.
The jar is in `build/libs/` (not the -sources one).

## Install
Put into `.minecraft/mods`: the Convert.JS jar, Fabric API, Fabric Language Kotlin.

## Make a JS mod (no compiling)
`.minecraft/convertjs/<your-mod>/main.js`  (try copying `examples/hello`)
In game: `/js reload`, then `/js hello`.

## API
- mc.print(text): message only you see
- mc.send(text): send chat or /command (max 1 per second)
- mc.command(name, function(args)): adds /js name
- mc.on("tick" | "join" | "message", function(text))
- mc.x(), mc.y(), mc.z(), mc.health()
- mc.menu(title, { "Button label": function, ... }): opens a menu (about 8 buttons fit)
- mc.hud(id, text): text in the top left; empty text removes it

Utility example: copy `examples/utility`, `/js reload`, `/js menu`.

## Dependencies
`mod.json` next to main.js: `{ "depends": ["library", "sodium"] }`
Each name is a JS mod folder or a Fabric mod id. JS dependencies load first.

## More API
- mc.export(name, fn) / mc.use("folder.name", args...)
- mc.hasMod(id)
- mc.after(ticks, fn), mc.every(ticks, fn)
- mc.save(key, value), mc.load(key) (stored as text)
- mc.yaw(), mc.heldItem()

## Connect a Java mod
Add the Convert.JS jar to your mod's build and "convertjs" to its fabric.mod.json "depends".

    ConvertApi.register("mymod:double", args -> Integer.parseInt(args[0]) * 2);
    ConvertApi.emit("mymod:boom", "hello");

In JS: `mc.call("mymod:double", "4")` and `mc.on("mymod:boom", function (text) {})`
A Java mod only works with JS if it registers functions like this.

## Full Java access (trusted mods only)
Add the folder name on its own line in `.minecraft/convertjs/trusted.txt`, then `/js reload`.
Scripts can then use any class as `Packages.full.class.Name` (see `examples/java-access`).
WARNING: a trusted script can do anything a jar mod can, including reading your files
and login session. Only trust code you have read and understand.

Limits: no mixins. Java listeners a script registers itself stay after /js reload
(restart the game to clear them). New blocks/items would need registration at game
start and would not work on servers that lack them.

## mc.mixin(point, function)
Points: "sendChat" (text), "sendCommand" (text without /), "attack".
Return false to cancel. These are fixed points, not free-form mixins.
