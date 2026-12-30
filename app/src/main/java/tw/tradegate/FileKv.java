package tw.tradegate;

import android.util.AtomicFile;

import tw.tradegate.core.Kv;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/** 每個 key 一個檔。K 棒一個幣就有幾十 KB，放 SharedPreferences 會讓每次改一點都整份重寫。 */
final class FileKv implements Kv {
    private final File dir;

    FileKv(File dir) {
        this.dir = dir;
    }

    /** key 可能含中文代號，編碼後才能當檔名。 */
    private AtomicFile file(String key) {
        try {
            return new AtomicFile(new File(dir, URLEncoder.encode(key, "UTF-8") + ".txt"));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public synchronized String get(String key) {
        try {
            return new String(file(key).readFully(), StandardCharsets.UTF_8);
        } catch (FileNotFoundException e) {
            return null;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public synchronized void put(String key, String value) {
        AtomicFile f = file(key);
        if (value == null) {
            f.delete();
            return;
        }
        if (!dir.isDirectory() && !dir.mkdirs()) throw new UncheckedIOException(new IOException("mkdir " + dir));
        FileOutputStream out = null;
        try {
            out = f.startWrite();
            out.write(value.getBytes(StandardCharsets.UTF_8));
            f.finishWrite(out); // 寫到一半斷電，下次讀到的還是舊的完整內容
        } catch (IOException e) {
            if (out != null) f.failWrite(out);
            throw new UncheckedIOException(e);
        }
    }
}
