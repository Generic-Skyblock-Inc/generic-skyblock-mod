package dev.gsm.features.settings

import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature

internal abstract class AutoUpdatingFeature(
    id: String,
    name: String,
    description: String,
    category: Category,
    defaultEnabled: Boolean,
) : Feature(id, name, description, category, defaultEnabled = defaultEnabled) {
    protected val autoUpdateOn: Boolean get() = false

    protected fun tryInstall(release: Release, mc: String): (() -> UpdateNotice?)? = null

    protected fun cancelInstall() = Unit
}
