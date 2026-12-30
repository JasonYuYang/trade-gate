package tw.tradegate;

import static org.junit.Assert.*;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import tw.tradegate.core.Kv;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;

/** core 的每個類別都要能在 Android 的 org.json 上載入（驗證位元碼），不然手機一開就當掉。 */
@RunWith(RobolectricTestRunner.class)
public class VerifyCoreTest {
    @Test
    public void everyCoreClassLoadsAgainstAndroidJson() throws Exception {
        Path dir = new File("../core/build/classes/java/main").toPath();
        assertTrue(Files.isDirectory(dir));
        int[] n = {0};
        try (Stream<Path> files = Files.walk(dir)) {
            for (Path p : (Iterable<Path>) files.filter(f -> f.toString().endsWith(".class"))::iterator) {
                String name = dir.relativize(p).toString().replace(File.separatorChar, '.').replaceAll("\\.class$", "");
                Class.forName(name, true, Kv.class.getClassLoader());
                n[0]++;
            }
        }
        assertTrue(n[0] > 40);
    }
}
