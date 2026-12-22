package dev.gsm.util

import java.nio.file.Path

object FolderOpener {
    fun open(folder: Path) {
        //? if >=26.3 {
        /*com.mojang.blaze3d.Blaze3D.openPath(folder)
        *///?} else {
        net.minecraft.util.Util.getPlatform().openPath(folder)
        //?}
    }
}
