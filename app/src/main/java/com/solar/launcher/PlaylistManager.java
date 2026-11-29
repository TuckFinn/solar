package com.solar.launcher;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** ponytail: M3U/M3U8 playlists under music tree + Playlists/ folder — line-based parse, no URL playlists. */
public final class PlaylistManager {
  public static final class Entry {
    public final String name;
    public final File sourceFile;
    public final List<File> tracks;

    public Entry(String name, File sourceFile, List<File> tracks) {
      this.name = name;
      this.sourceFile = sourceFile;
      this.tracks = tracks != null ? tracks : new ArrayList<File>();
    }
  }

  private PlaylistManager() {}

  public static File playlistsDir(File musicRoot) {
    return new File(musicRoot, "Playlists");
  }

  public static List<Entry> scan(File musicRoot) {
    List<Entry> out = new ArrayList<Entry>();
    if (musicRoot == null || !musicRoot.isDirectory()) return out;
    // 2026-11-29 — one seen-set for both passes, keyed case-insensitively: the SD
    // card is FAT, so Music/playlists and Music/Playlists are one folder, and 2Y1's
    // is named "playlists" -- the walk didn't skip it (exact-case name check) and
    // the dedicated pass read it again, so every playlist was listed twice.
    java.util.Set<String> seen = new java.util.HashSet<String>();
    collectM3u(musicRoot, musicRoot, out, seen);
    File dedicated = playlistsDir(musicRoot);
    if (dedicated.isDirectory()) collectM3u(dedicated, musicRoot, out, seen);
    return out;
  }

  private static void collectM3u(File dir, File musicRoot, List<Entry> out, java.util.Set<String> seen) {
    File[] files = dir.listFiles();
    if (files == null) return;
    for (File f : files) {
      if (f.isDirectory()) {
        if (!f.getName().equalsIgnoreCase("Playlists")
            || dir.getAbsolutePath().equalsIgnoreCase(playlistsDir(musicRoot).getAbsolutePath())) {
          collectM3u(f, musicRoot, out, seen);
        }
      } else if (isM3u(f)) {
        String key = f.getAbsolutePath().toLowerCase(java.util.Locale.US);
        if (seen.add(key)) {
          Entry e = parse(f, musicRoot);
          out.add(e);
        }
      }
    }
  }

  public static boolean isM3u(File f) {
    if (f == null || !f.isFile()) return false;
    String n = f.getName().toLowerCase(Locale.US);
    return n.endsWith(".m3u") || n.endsWith(".m3u8");
  }

  public static Entry parse(File m3u, File musicRoot) {
    synchronized (PlaylistManager.class) { LIST_CACHE.clear(); }   // fresh listings per playlist
    String label = m3u.getName();
    int dot = label.lastIndexOf('.');
    if (dot > 0) label = label.substring(0, dot);
    List<File> tracks = new ArrayList<File>();
    try {
      BufferedReader br = new BufferedReader(new InputStreamReader(new FileInputStream(m3u), "UTF-8"));
      String line;
      String pendingTitle = null;
      while ((line = br.readLine()) != null) {
        line = line.trim();
        if (line.isEmpty()) continue;
        if (line.startsWith("#")) {
          if (line.startsWith("#EXTINF:")) {
            int comma = line.lastIndexOf(',');
            pendingTitle = comma >= 0 && comma + 1 < line.length() ? line.substring(comma + 1).trim() : null;
          }
          continue;
        }
        File resolved = resolvePath(line, m3u.getParentFile(), musicRoot);
        if (resolved != null && resolved.isFile()) tracks.add(resolved);
        pendingTitle = null;
      }
      br.close();
    } catch (Exception ignored) {}
    return new Entry(label, m3u, tracks);
  }

  static File resolvePath(String raw, File playlistDir, File musicRoot) {
    if (raw == null) return null;
    String p = raw.trim();
    if (p.isEmpty()) return null;
    if (p.startsWith("file://")) p = p.substring(7);
    File f = new File(p);
    if (f.isFile()) return f;
    if (!f.isAbsolute() && playlistDir != null) {
      File rel = new File(playlistDir, p);
      if (rel.isFile()) return trueCase(playlistDir, p, rel);
    }
    if (musicRoot != null) {
      File under = new File(musicRoot, p);
      if (under.isFile()) return trueCase(musicRoot, p, under);
    }
    return null;
  }

  /**
   * 2026-11-29 — The path as the folders are really spelled. The SD card is FAT, so
   * "playlists/Hearts/x.mp3" opens Music/Playlists/Hearts/x.mp3, but the library DB
   * and tag caches are keyed by the real spelling: 1Y1 (folder "Playlists", m3u lines
   * from nookTunes say "playlists/") showed Hearts as raw file names, online or off.
   * Falls back to {@code fallback} when a part can't be matched.
   */
  /** Folder listings for trueCase, reused across one playlist's lines. */
  private static final java.util.Map<String, String[]> LIST_CACHE = new java.util.HashMap<String, String[]>();

  private static synchronized String[] listCached(File dir) {
    String k = dir.getPath();
    if (!LIST_CACHE.containsKey(k)) {
      if (LIST_CACHE.size() > 256) LIST_CACHE.clear();
      LIST_CACHE.put(k, dir.list());
    }
    return LIST_CACHE.get(k);
  }

  static File trueCase(File base, String rel, File fallback) {
    File cur = base;
    for (String part : rel.replace('\\', '/').split("/")) {
      if (part.isEmpty() || ".".equals(part)) continue;
      if ("..".equals(part)) {
        cur = cur.getParentFile();
        if (cur == null) return fallback;
        continue;
      }
      File exact = new File(cur, part);
      String[] names = listCached(cur);
      String match = null;
      if (names != null) {
        for (String n : names) {
          if (n.equals(part)) { match = n; break; }
          if (match == null && n.equalsIgnoreCase(part)) match = n;
        }
      }
      cur = match != null ? new File(cur, match) : exact;
    }
    return cur.isFile() ? cur : fallback;
  }

  public static void saveM3u(Entry entry, File dest) throws Exception {
    if (entry == null || dest == null) throw new IllegalArgumentException("entry/dest");
    File parent = dest.getParentFile();
    if (parent != null && !parent.exists()) parent.mkdirs();
    BufferedWriter w = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(dest), "UTF-8"));
    w.write("#EXTM3U\n");
    for (File t : entry.tracks) {
      if (t == null || !t.isFile()) continue;
      String title = t.getName();
      int dot = title.lastIndexOf('.');
      if (dot > 0) title = title.substring(0, dot);
      w.write("#EXTINF:-1," + title + "\n");
      w.write(t.getAbsolutePath() + "\n");
    }
    w.close();
  }

  /** Write M3U with paths relative to the playlist file directory. */
  public static void saveM3uRelative(Entry entry, File dest) throws Exception {
    if (entry == null || dest == null) throw new IllegalArgumentException("entry/dest");
    File baseDir = dest.getParentFile();
    if (baseDir != null && !baseDir.exists()) baseDir.mkdirs();
    BufferedWriter w = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(dest), "UTF-8"));
    w.write("#EXTM3U\n");
    for (File t : entry.tracks) {
      if (t == null || !t.isFile()) continue;
      String title = t.getName();
      int dot = title.lastIndexOf('.');
      if (dot > 0) title = title.substring(0, dot);
      w.write("#EXTINF:-1," + title + "\n");
      w.write(relativize(baseDir, t) + "\n");
    }
    w.close();
  }

  /** ponytail: M3U paths use forward slashes and may point to sibling folders. */
  static String relativize(File baseDir, File file) {
    if (baseDir == null || file == null) return file != null ? file.getAbsolutePath() : "";
    try {
      String path = relativePath(baseDir.getCanonicalPath(), file.getCanonicalPath());
      if (path == null || path.isEmpty()) return file.getName();
      return path;
    } catch (Exception ignored) {}
    return file.getAbsolutePath();
  }

  private static String relativePath(String baseDir, String file) {
    String base = normalizePath(baseDir);
    String target = normalizePath(file);
    if (!sameRoot(base, target)) return target;
    String[] baseParts = pathParts(base);
    String[] targetParts = pathParts(target);
    int common = 0;
    int max = Math.min(baseParts.length, targetParts.length);
    while (common < max && baseParts[common].equals(targetParts[common])) common++;

    StringBuilder out = new StringBuilder();
    for (int i = common; i < baseParts.length; i++) {
      if (baseParts[i].length() == 0) continue;
      if (out.length() > 0) out.append('/');
      out.append("..");
    }
    for (int i = common; i < targetParts.length; i++) {
      if (targetParts[i].length() == 0) continue;
      if (out.length() > 0) out.append('/');
      out.append(targetParts[i]);
    }
    return out.toString();
  }

  private static String normalizePath(String path) {
    return path == null ? "" : path.replace('\\', '/');
  }

  private static String[] pathParts(String path) {
    String p = path;
    while (p.startsWith("/")) p = p.substring(1);
    while (p.endsWith("/") && p.length() > 1) p = p.substring(0, p.length() - 1);
    if (p.isEmpty() || "/".equals(p)) return new String[0];
    return p.split("/");
  }

  private static boolean sameRoot(String a, String b) {
    boolean aAbs = a.startsWith("/");
    boolean bAbs = b.startsWith("/");
    if (aAbs != bAbs) return false;
    if (a.length() >= 2 && b.length() >= 2 && a.charAt(1) == ':' && b.charAt(1) == ':') {
      return Character.toLowerCase(a.charAt(0)) == Character.toLowerCase(b.charAt(0));
    }
    return true;
  }

  public static Entry fromTracks(String name, List<File> tracks) {
    return new Entry(name, null, new ArrayList<File>(tracks));
  }

  /** Filesystem-safe base name for a new M3U (no extension). */
  public static String safeFileName(String displayName) {
    if (displayName == null) return "Playlist";
    String s = displayName.trim();
    if (s.isEmpty()) return "Playlist";
    s = s.replaceAll("[\\\\/:*?\"<>|]", "_");
    s = s.replaceAll("\\s+", " ").trim();
    if (s.isEmpty()) return "Playlist";
    if (s.length() > 80) s = s.substring(0, 80).trim();
    return s;
  }

  /** Unique .m3u path under dir — appends (n) on collision. */
  public static File uniqueM3uFile(File dir, String baseName) {
    String safe = safeFileName(baseName);
    File m3u = new File(dir, safe + ".m3u");
    int n = 1;
    while (m3u.exists()) {
      m3u = new File(dir, safe + " (" + n + ").m3u");
      n++;
    }
    return m3u;
  }

  /** Create a new playlist under musicRoot/Playlists/. */
  public static Entry createPlaylist(File musicRoot, String displayName, List<File> tracks)
      throws Exception {
    if (musicRoot == null || !musicRoot.isDirectory()) {
      throw new IllegalArgumentException("musicRoot");
    }
    File dir = playlistsDir(musicRoot);
    if (!dir.exists() && !dir.mkdirs()) {
      throw new IllegalStateException("mkdir Playlists");
    }
    String label = displayName != null ? displayName.trim() : "";
    if (label.isEmpty()) label = "Playlist";
    File dest = uniqueM3uFile(dir, label);
    List<File> list = tracks != null ? new ArrayList<File>(tracks) : new ArrayList<File>();
    Entry entry = new Entry(label, dest, list);
    saveM3u(entry, dest);
    return new Entry(label, dest, list);
  }

  /** Merge tracks into an existing M3U — skips duplicate paths. */
  public static Entry appendTracks(File m3u, File musicRoot, List<File> toAdd) throws Exception {
    if (m3u == null || !m3u.isFile()) throw new IllegalArgumentException("m3u");
    Entry existing = parse(m3u, musicRoot);
    java.util.LinkedHashSet<String> seen = new java.util.LinkedHashSet<String>();
    List<File> merged = new ArrayList<File>();
    for (File t : existing.tracks) {
      if (t == null || !t.isFile()) continue;
      String key = canonicalKey(t);
      if (seen.add(key)) merged.add(t);
    }
    if (toAdd != null) {
      for (File t : toAdd) {
        if (t == null || !t.isFile()) continue;
        String key = canonicalKey(t);
        if (seen.add(key)) {
          merged.add(t);
        }
      }
    }
    Entry out = new Entry(existing.name, m3u, merged);
    saveM3u(out, m3u);
    return out;
  }

  private static String canonicalKey(File f) {
    try {
      return f.getCanonicalPath();
    } catch (Exception ignored) {
      return f.getAbsolutePath();
    }
  }

  /** Delete local M3U playlist file — does not remove referenced audio files. */
  public static boolean deletePlaylistFile(File m3u) {
    if (m3u == null || !m3u.isFile()) return false;
    return m3u.delete();
  }

  /**
   * 2026-07-20 — Soft safety net for streamed add-to-playlist (not the primary windowing strategy).
   * Layman: stop after this many new songs so a huge artist cannot fill all RAM with File objects.
   * Reversal: Integer.MAX_VALUE or rely only on caller-side collect.
   */
  public static final int PATH_CHUNK_SOFT_CAP = 50_000;

  /**
   * 2026-07-20 — One page of absolute paths for streamed playlist write.
   * Layman: hand the writer the next small batch of song paths, then forget them.
   * Technical: null/empty ends the stream; PlaylistManager never holds the full add set.
   */
  public interface PathChunkSource {
    /** Next absolute path page; null or empty means done. */
    List<String> nextChunk();
  }

  /**
   * 2026-07-20 — Create M3U by streaming path chunks (no full File list in RAM).
   * Layman: build a new playlist one small batch of songs at a time.
   * Technical: writes #EXTM3U lines as chunks arrive; softCap stops runaway adds.
   * Reversal: {@link #createPlaylist(File, String, List)}.
   * @return entry with empty tracks list + caller uses {@link ChunkWriteResult#added} for toast count
   */
  public static ChunkWriteResult createPlaylistFromPathChunks(File musicRoot, String displayName,
          PathChunkSource source, int softCap) throws Exception {
    if (musicRoot == null || !musicRoot.isDirectory()) {
      throw new IllegalArgumentException("musicRoot");
    }
    File dir = playlistsDir(musicRoot);
    if (!dir.exists() && !dir.mkdirs()) {
      throw new IllegalStateException("mkdir Playlists");
    }
    String label = displayName != null ? displayName.trim() : "";
    if (label.isEmpty()) label = "Playlist";
    File dest = uniqueM3uFile(dir, label);
    int cap = softCap > 0 ? softCap : PATH_CHUNK_SOFT_CAP;
    int written = writeM3uFromChunks(dest, null, source, cap);
    return new ChunkWriteResult(new Entry(label, dest, new ArrayList<File>()), written);
  }

  /**
   * 2026-07-20 — Append path chunks to an existing M3U with path dedupe (streamed).
   * Layman: add songs to a playlist in small batches instead of one giant list in memory.
   * Technical: existing paths stay in a String set for dedupe; new paths written in pages.
   * Reversal: {@link #appendTracks(File, File, List)}.
   */
  public static ChunkWriteResult appendPathChunks(File m3u, File musicRoot, PathChunkSource source,
          int softCap) throws Exception {
    if (m3u == null || !m3u.isFile()) throw new IllegalArgumentException("m3u");
    Entry existing = parse(m3u, musicRoot);
    java.util.LinkedHashSet<String> seen = new java.util.LinkedHashSet<String>();
    for (File t : existing.tracks) {
      if (t == null || !t.isFile()) continue;
      seen.add(canonicalKey(t));
    }
    int cap = softCap > 0 ? softCap : PATH_CHUNK_SOFT_CAP;
    int added = writeM3uFromChunks(m3u, seen, source, cap);
    return new ChunkWriteResult(new Entry(existing.name, m3u, new ArrayList<File>()), added);
  }

  /** 2026-07-20 — Result of a streamed playlist write (entry + how many paths added). */
  public static final class ChunkWriteResult {
    public final Entry entry;
    public final int added;

    public ChunkWriteResult(Entry entry, int added) {
      this.entry = entry;
      this.added = added;
    }
  }

  /**
   * 2026-07-20 — Write #EXTM3U: optional existing seen-keys first, then stream new path chunks.
   * Layman: open the playlist file and copy song paths in, a page at a time.
   * Technical: when seen!=null, rewrite existing keys then append unseen chunk paths.
   */
  private static int writeM3uFromChunks(File dest, java.util.LinkedHashSet<String> seen,
          PathChunkSource source, int softCap) throws Exception {
    File parent = dest.getParentFile();
    if (parent != null && !parent.exists()) parent.mkdirs();
    File tmp = new File(dest.getAbsolutePath() + ".tmp");
    BufferedWriter w = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(tmp), "UTF-8"));
    int added = 0;
    try {
      w.write("#EXTM3U\n");
      if (seen != null) {
        for (String key : seen) {
          if (key == null || key.isEmpty()) continue;
          File t = new File(key);
          if (!t.isFile()) continue;
          writeExtInfLine(w, t);
        }
      }
      if (source != null) {
        if (seen == null) seen = new java.util.LinkedHashSet<String>();
        while (added < softCap) {
          List<String> chunk = source.nextChunk();
          if (chunk == null || chunk.isEmpty()) break;
          for (int i = 0; i < chunk.size() && added < softCap; i++) {
            String path = chunk.get(i);
            if (path == null || path.isEmpty()) continue;
            File t = new File(path);
            if (!t.isFile()) continue;
            String key = canonicalKey(t);
            if (!seen.add(key)) continue;
            writeExtInfLine(w, t);
            added++;
          }
        }
      }
    } finally {
      w.close();
    }
    if (dest.exists() && !dest.delete()) {
      tmp.delete();
      throw new IllegalStateException("replace m3u");
    }
    if (!tmp.renameTo(dest)) {
      tmp.delete();
      throw new IllegalStateException("rename m3u");
    }
    return added;
  }

  /** Write one #EXTINF + path line for an audio file. 2026-07-20 */
  private static void writeExtInfLine(BufferedWriter w, File t) throws Exception {
    String title = t.getName();
    int dot = title.lastIndexOf('.');
    if (dot > 0) title = title.substring(0, dot);
    w.write("#EXTINF:-1," + title + "\n");
    w.write(t.getAbsolutePath() + "\n");
  }
}
