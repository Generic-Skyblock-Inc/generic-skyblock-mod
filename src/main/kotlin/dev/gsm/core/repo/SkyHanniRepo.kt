package dev.gsm.core.repo

import kotlinx.serialization.json.Json
import net.fabricmc.loader.api.FabricLoader

object SkyHanniRepo {
    private const val BASE_URL = "https://raw.githubusercontent.com/hannibal002/SkyHanni-REPO/main"

    internal val json = Json { ignoreUnknownKeys = true }

    val data = RepoData(BASE_URL) { FabricLoader.getInstance().configDir.resolve("gsm/repo") }

    val skulls = constant("Skulls", SkullTextures::parse)

    fun <T : Any> constant(name: String, parse: (String) -> T): RepoData.RepoFile<T> = data.file("constants/$name.json", parse)
}
