package org.agmas.noellesroles.client;

import io.wifi.utils.SreI18n;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IlliterateTextClientHandleTest {
    @Test
    void clientCanStartWhenAnAddonSuppliesTheFirstLanguageFile(@TempDir Path addon) throws Exception {
        // At client startup the skin pack may supply the first resource for this namespace.
        String lang = "assets/starrailexpress/lang/zh_cn.json";
        Path file = Files.createDirectories(addon.resolve(lang).getParent()).resolve("zh_cn.json");
        Files.writeString(file, "{\"item.addon.skin\":\"Skin\"}");
        URL[] roots = {addon.toUri().toURL(),
                IlliterateTextClientHandle.class.getProtectionDomain().getCodeSource().getLocation()};
        try (var client = new URLClassLoader(roots, getClass().getClassLoader()) {
            @Override
            public URL getResource(String name) {
                return name.equals(lang) ? findResource(name) : super.getResource(name);
            }

            @Override
            protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                if (!name.equals(IlliterateTextClientHandle.class.getName()) && !name.equals(SreI18n.class.getName())) {
                    return super.loadClass(name, resolve);
                }
                Class<?> loaded = findLoadedClass(name);
                if (loaded == null) loaded = findClass(name);
                if (resolve) resolveClass(loaded);
                return loaded;
            }
        }) {
            assertEquals(file.toUri().toURL(), client.getResource(lang));
            var handler = Class.forName(IlliterateTextClientHandle.class.getName(), true, client);
            var scramble = handler.getMethod("scrambleCodePoint", int.class, int.class);
            int changed = 0;
            for (int i = 0; i < 512; i++) {
                int result = (int) scramble.invoke(null, i, 0x4E00);
                assertTrue(result >= 0x4E00 && result <= 0x9FFF);
                if (result != 0x4E00) changed++;
            }
            assertTrue(changed > 0 && changed < 512);
            assertEquals(32, scramble.invoke(null, 0, 32));
        }
    }
}
