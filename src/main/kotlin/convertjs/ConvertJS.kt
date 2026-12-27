package convertjs

import com.google.gson.JsonParser
import com.mojang.brigadier.arguments.StringArgumentType
import net.fabricmc.api.ClientModInitializer
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback
import net.fabricmc.fabric.api.client.command.v2.ClientCommands
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents
import net.fabricmc.fabric.api.client.message.v1.ClientSendMessageEvents
import net.fabricmc.fabric.api.event.client.player.ClientPreAttackCallback
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents
import net.fabricmc.loader.api.FabricLoader
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.components.Button
import net.minecraft.client.gui.components.StringWidget
import net.minecraft.client.gui.screens.Screen
import net.minecraft.resources.Identifier
import net.minecraft.network.chat.Component
import org.mozilla.javascript.*
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.*
import org.mozilla.javascript.Function as JsFunction

object ConvertJS : ClientModInitializer {
    private class Hook(val mod: String, val scope: Scriptable, val fn: JsFunction)

    private val commands = mutableMapOf<String, Hook>()
    private val events = mutableMapOf<String, MutableList<Hook>>()
    private val hud = linkedMapOf<String, String>()
    private var pending: Screen? = null
    private class Timer(val hook: Hook, var left: Int, val every: Int)
    private val timers = mutableListOf<Timer>()
    private val exports = mutableMapOf<String, Hook>()
    private val loaded = mutableSetOf<String>()
    private val loading = mutableSetOf<String>()

    private class JsMenu(title: String, private val buttons: List<Pair<String, () -> Unit>>) :
        Screen(Component.literal(title)) {
        override fun init() {
            val left = width / 2 - 100
            addRenderableWidget(StringWidget(left, 20, 200, 12, title, font))
            buttons.forEachIndexed { i, (label, action) ->
                addRenderableWidget(Button.builder(Component.literal(label)) { onClose(); action() }
                    .bounds(left, 40 + i * 24, 200, 20).build())
            }
        }
    }

    private var deadline = 0L
    private var lastSend = 0L
    private val folder: Path get() = FabricLoader.getInstance().gameDir.resolve("convertjs")

    private val factory = object : ContextFactory() {
        override fun makeContext(): Context = super.makeContext().apply {
            optimizationLevel = -1
            applicationClassLoader = ConvertJS::class.java.classLoader
            languageVersion = Context.VERSION_ES6
            instructionObserverThreshold = 10_000
        }
        override fun observeInstructionCount(cx: Context?, count: Int) {
            if (deadline != 0L && System.currentTimeMillis() > deadline) throw Error("script took too long")
        }
    }

    private fun <T> js(block: (Context) -> T): T {
        val before = deadline
        deadline = System.currentTimeMillis() + 500
        val cx = factory.enterContext()
        try { return block(cx) } finally { Context.exit(); deadline = before }
    }

    private fun say(text: String) {
        Minecraft.getInstance().player?.sendSystemMessage(Component.literal(text))
    }

    private fun report(mod: String, e: Throwable) {
        println("[Convert.JS] $mod: ${e.message}")
        say("§c[$mod] ${e.message}")
    }

    private fun run(hook: Hook, vararg args: Any) {
        try { js { hook.fn.call(it, hook.scope, hook.scope, arrayOf(*args)) } }
        catch (e: Throwable) { report(hook.mod, e) }
    }

    internal fun fire(event: String, vararg args: Any) {
        events[event]?.toList()?.forEach { run(it, *args) }
    }

    private fun allow(point: String, vararg args: Any): Boolean {
        var allowed = true
        events["mixin:$point"]?.toList()?.forEach { hook ->
            try {
                val result = js { hook.fn.call(it, hook.scope, hook.scope, arrayOf(*args)) }
                if (result == false) allowed = false
            } catch (e: Throwable) { report(hook.mod, e) }
        }
        return allowed
    }

    private fun ScriptableObject.define(name: String, body: (Array<out Any?>) -> Any?) {
        val owner = this
        val f = object : BaseFunction() {
            override fun call(cx: Context?, scope: Scriptable?, thisObj: Scriptable?, args: Array<out Any?>): Any =
                body(args) ?: Undefined.instance
        }
        f.parentScope = owner.parentScope ?: owner
        f.prototype = ScriptableObject.getFunctionPrototype(f.parentScope)
        ScriptableObject.putProperty(owner, name, f)
    }

    private fun load(dir: Path) = js { cx ->
        val mod = dir.name
        val list = folder.resolve("trusted.txt")
        val trusted = list.exists() && list.readLines().any { it.trim() == mod }
        val scope = if (trusted) cx.initStandardObjects() else cx.initSafeStandardObjects()
        val mc = cx.newObject(scope) as ScriptableObject
        ScriptableObject.putProperty(scope, "mc", mc)
        fun text(a: Array<out Any?>, i: Int = 0) = Context.toString(a.getOrNull(i))
        fun hook(a: Array<out Any?>) = Hook(mod, scope, a[1] as JsFunction)

        mc.define("print") { say(text(it)); null }
        mc.define("command") { commands[text(it)] = hook(it); null }
        mc.define("on") { events.getOrPut(text(it)) { mutableListOf() }.add(hook(it)); null }
        mc.define("send") {
            val now = System.currentTimeMillis()
            if (now - lastSend >= 1000) {
                lastSend = now
                val msg = text(it)
                val net = Minecraft.getInstance().player?.connection
                if (msg.startsWith("/")) net?.sendCommand(msg.drop(1)) else net?.sendChat(msg)
            }
            null
        }
        mc.define("hud") {
            val id = "$mod:${text(it)}"
            val value = text(it, 1)
            if (value.isEmpty()) hud.remove(id) else hud[id] = value
            null
        }
        mc.define("menu") { a ->
            val items = a[1] as Scriptable
            val buttons = items.ids.mapNotNull { key ->
                val label = key.toString()
                val fn = ScriptableObject.getProperty(items, label) as? JsFunction
                fn?.let { f -> label to { run(Hook(mod, scope, f)) } }
            }
            pending = JsMenu(text(a), buttons)
            null
        }
        mc.define("mixin") {
            val point = text(it)
            if (point !in setOf("sendChat", "sendCommand", "attack")) throw Error("unknown mixin point: $point")
            events.getOrPut("mixin:$point") { mutableListOf() }.add(hook(it))
            null
        }

        mc.define("export") { exports["$mod.${text(it)}"] = hook(it); null }
        mc.define("use") { a ->
            val target = exports[text(a)] ?: throw Error("no export: ${text(a)}")
            val rest: Array<Any?> = a.drop(1).toTypedArray()
            target.fn.call(Context.getCurrentContext(), target.scope, target.scope, rest)
        }

        mc.define("hasMod") { FabricLoader.getInstance().isModLoaded(text(it)) || text(it) in loaded }
        mc.define("call") { a ->
            val f = ConvertApi.functions[text(a)] ?: throw Error("no Java function: ${text(a)}")
            val result = f.apply(Array(a.size - 1) { i -> text(a, i + 1) })
            when (result) {
                null -> null
                is Boolean -> result
                is Number -> result.toDouble()
                else -> result.toString()
            }
        }

        fun timer(a: Array<out Any?>, repeat: Boolean) {
            val ticks = Context.toNumber(a[0]).toInt().coerceAtLeast(1)
            timers.add(Timer(hook(a), ticks, if (repeat) ticks else 0))
        }
        mc.define("after") { timer(it, false); null }
        mc.define("every") { timer(it, true); null }

        val file = dir.resolve("data.properties")
        val data = java.util.Properties()
        if (file.exists()) file.reader().use { data.load(it) }
        mc.define("save") { a ->
            data.setProperty(text(a), text(a, 1))
            file.writer().use { data.store(it, null) }
            null
        }
        mc.define("load") { data.getProperty(text(it)) }

        mc.define("yaw") { Minecraft.getInstance().player?.yRot?.toDouble() }
        mc.define("heldItem") { Minecraft.getInstance().player?.mainHandItem?.hoverName?.string }
        mc.define("x") { Minecraft.getInstance().player?.x }
        mc.define("y") { Minecraft.getInstance().player?.y }
        mc.define("z") { Minecraft.getInstance().player?.z }
        mc.define("health") { Minecraft.getInstance().player?.health?.toDouble() }

        try {
            dir.listDirectoryEntries("*.js").sorted().forEach {
                cx.evaluateString(scope, it.readText(), "$mod/${it.name}", 1, null)
            }
        } catch (e: Throwable) { throw IllegalStateException(e.message, e) }
    }

    private fun reload(): Int {
        commands.clear()
        events.clear()
        hud.clear()
        pending = null
        timers.clear()
        exports.clear()
        loaded.clear()
        loading.clear()
        Files.createDirectories(folder)
        val mods = folder.listDirectoryEntries().filter { it.isDirectory() }.sorted()
        val byName = mods.associateBy { it.name }
        byName.keys.forEach { loadWithDepends(it, byName) }
        return loaded.size
    }

    private fun loadWithDepends(name: String, all: Map<String, Path>): Boolean {
        if (name in loaded) return true
        val dir = all[name] ?: return FabricLoader.getInstance().isModLoaded(name)
        if (!loading.add(name)) return false
        try {
            val info = dir.resolve("mod.json")
            val depends = if (info.exists())
                JsonParser.parseString(info.readText()).asJsonObject.getAsJsonArray("depends")
                    ?.map { it.asString }.orEmpty()
            else emptyList()
            val missing = depends.filterNot { loadWithDepends(it, all) }
            if (missing.isNotEmpty()) throw IllegalStateException("missing dependency: ${missing.joinToString()}")
            load(dir)
            loaded.add(name)
            return true
        } catch (e: Throwable) {
            report(name, e)
            return false
        }
    }

    override fun onInitializeClient() {
        reload()

        ClientSendMessageEvents.ALLOW_CHAT.register { allow("sendChat", it) }
        ClientSendMessageEvents.ALLOW_COMMAND.register { allow("sendCommand", it) }
        ClientPreAttackCallback.EVENT.register { _, _, clicks -> clicks != 0 && !allow("attack") }

        ClientCommandRegistrationCallback.EVENT.register { dispatcher, _ ->
            dispatcher.register(
                ClientCommands.literal("js")
                    .then(ClientCommands.literal("reload").executes {
                        say("§aConvert.JS loaded ${reload()} mod(s)"); 1
                    })
                    .then(ClientCommands.argument("input", StringArgumentType.greedyString())
                        .suggests { _, builder -> commands.keys.forEach { builder.suggest(it) }; builder.buildFuture() }
                        .executes { ctx ->
                            val input = StringArgumentType.getString(ctx, "input")
                            val name = input.substringBefore(' ')
                            val hook = commands[name]
                            if (hook == null) say("§cNo JS command: $name")
                            else run(hook, input.substringAfter(' ', ""))
                            1
                        })
            )
        }
        ClientTickEvents.END_CLIENT_TICK.register { client ->
            if (client.player != null) {
                fire("tick")
                timers.toList().forEach {
                    if (--it.left <= 0) {
                        if (it.every > 0) it.left = it.every else timers.remove(it)
                        run(it.hook)
                    }
                }
            }
            pending?.let { pending = null; client.gui.setScreen(it) }
        }
        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath("convertjs", "hud")) { graphics ->
            hud.values.forEachIndexed { i, line ->
                graphics.text(Minecraft.getInstance().font, line, 5, 5 + i * 11, -1, true)
            }
        }
        ClientPlayConnectionEvents.JOIN.register { _, _, client -> client.execute { fire("join") } }
        ClientReceiveMessageEvents.GAME.register { message, overlay -> if (!overlay) fire("message", message.string) }
        ClientReceiveMessageEvents.CHAT.register { message, _, _, _, _ -> fire("message", message.string) }
    }
}
