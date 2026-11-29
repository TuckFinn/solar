package com.solar.launcher;

import static org.junit.Assert.assertEquals;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.file.Files;
import java.util.List;
import org.junit.Assume;
import org.junit.Test;

/**
 * 2026-11-29 — FAT ignores case, so Music/Playlists and Music/playlists are one folder.
 * Run on a case-insensitive disk (macOS default, like the Y1's SD card); skipped otherwise.
 */
public class PlaylistCaseTest {
    private static File mk(File f) throws Exception {
        f.getParentFile().mkdirs();
        new FileOutputStream(f).close();
        return f;
    }

    private static void write(File f, String text) throws Exception {
        f.getParentFile().mkdirs();
        Files.write(f.toPath(), text.getBytes("UTF-8"));
    }

    private static boolean caseInsensitive(File dir) {
        return new File(dir.getAbsolutePath().toUpperCase()).exists()
                && new File(dir, "X").getAbsolutePath().equals(new File(dir, "X").getAbsolutePath());
    }

    @Test
    public void lowercasePlaylistsFolderIsListedOnce() throws Exception {
        File root = Files.createTempDirectory("music").toFile();
        Assume.assumeTrue(caseInsensitive(root));
        mk(new File(root, "playlists/Hearts/01 - A - B.mp3"));
        write(new File(root, "playlists/Hearts.m3u"), "#EXTM3U\nplaylists/Hearts/01 - A - B.mp3\n");
        List<PlaylistManager.Entry> lists = PlaylistManager.scan(root);
        assertEquals("one Hearts, not two", 1, lists.size());
    }

    @Test
    public void entriesResolveToTheRealFolderSpelling() throws Exception {
        File root = Files.createTempDirectory("music").toFile();
        Assume.assumeTrue(caseInsensitive(root));
        File song = mk(new File(root, "Playlists/Hearts/01 - Marvin Gaye - Distant Lover.mp3"));
        File m3u = new File(root, "Playlists/Hearts.m3u");
        write(m3u, "#EXTM3U\nplaylists/Hearts/01 - Marvin Gaye - Distant Lover.mp3\n");
        PlaylistManager.Entry e = PlaylistManager.parse(m3u, root);
        assertEquals(1, e.tracks.size());
        assertEquals(song.getAbsolutePath(), e.tracks.get(0).getAbsolutePath());
    }
}
