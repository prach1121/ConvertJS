package convertjs

import net.minecraft.client.Minecraft
import java.util.function.Function

object ConvertApi {
    internal val functions = mutableMapOf<String, Function<Array<String>, Any?>>()

    @JvmStatic
    fun register(name: String, function: Function<Array<String>, Any?>) {
        functions[name] = function
    }

    @JvmStatic
    fun emit(event: String, text: String) {
        Minecraft.getInstance().execute { ConvertJS.fire(event, text) }
    }
}
