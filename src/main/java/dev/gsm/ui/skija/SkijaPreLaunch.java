package dev.gsm.ui.skija;

import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import javax.management.ObjectName;
import net.fabricmc.loader.api.entrypoint.PreLaunchEntrypoint;
import org.slf4j.LoggerFactory;

public final class SkijaPreLaunch implements PreLaunchEntrypoint {
    @Override
    public void onPreLaunch() {
        try {
            var directives = Files.createTempFile("gsm-vulkan-compiler-", ".json");
            try {
                Files.writeString(directives, """
                    [{
                        "match": "com.mojang.blaze3d.vulkan.VulkanGpuSurface::*",
                        "Exclude": true
                    }]
                    """);
                var result = ManagementFactory.getPlatformMBeanServer().invoke(
                    new ObjectName("com.sun.management:type=DiagnosticCommand"), "compilerDirectivesAdd",
                    new Object[]{new String[]{directives.toString()}}, new String[]{String[].class.getName()}
                );
                if (!result.toString().contains("1 compiler directives added")) {
                    throw new IllegalStateException(result.toString().strip());
                }
            } finally {
                Files.deleteIfExists(directives);
            }
        } catch (Exception failure) {
            LoggerFactory.getLogger(SkijaPreLaunch.class).debug("Could not exclude Vulkan surface methods from JIT compilation", failure);
        }
    }
}
