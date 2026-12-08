package dev.gsm.core.repo

import dev.gsm.CoreShutdown

internal object NeuConstants {
    private const val RAW_URL = "https://raw.githubusercontent.com/NotEnoughUpdates/NotEnoughUpdates-REPO/master"

    private val data = RepoData(RAW_URL) { repoCacheDir.resolve("neu-constants") }

    init {
        CoreShutdown.onStop { data.close() }
    }

    fun <T : Any> file(name: String, parse: (String) -> T): RepoData.RepoFile<T> = data.file("constants/$name", parse)
}
