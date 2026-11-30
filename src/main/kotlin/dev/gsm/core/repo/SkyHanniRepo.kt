package dev.gsm.core.repo

import kotlinx.serialization.json.Json

object SkyHanniRepo {
    private const val BASE_URL = "https://raw.githubusercontent.com/hannibal002/SkyHanni-REPO/main"

    internal val json = Json { ignoreUnknownKeys = true }

    val data = RepoData(BASE_URL) { repoCacheDir }

    val skulls = constant("Skulls", SkullTextures::parse)

    fun <T : Any> constant(name: String, parse: (String) -> T): RepoData.RepoFile<T> = data.file("constants/$name.json", parse)
}
