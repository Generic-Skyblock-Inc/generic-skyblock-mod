package dev.gsm.core.repo

object SkyHanniRepo {
    private const val BASE_URL = "https://raw.githubusercontent.com/hannibal002/SkyHanni-REPO/main"

    val data = RepoData(BASE_URL) { repoSourceDir { skyHanniRepoDir } }

    val skulls = constant("Skulls", SkullTextures::parse)

    fun <T : Any> constant(name: String, parse: (String) -> T): RepoData.RepoFile<T> = data.file("constants/$name.json", parse)
}
