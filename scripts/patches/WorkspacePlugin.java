package com.wskbuild.mydeepseek;

import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

import org.json.JSONArray;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/** App-private workspace. Paths are normalized and confined to filesDir/workspace. */
@CapacitorPlugin(name = "Workspace")
public final class WorkspacePlugin extends Plugin {
    private static final int MAX_FILE_BYTES = 2 * 1024 * 1024;
    private File root;

    @Override public void load() {
        super.load();
        root = new File(getContext().getFilesDir(), "workspace");
        if (!root.exists()) root.mkdirs();
        File index = new File(root, "index.html");
        if (!index.exists()) {
            String starter = "<!doctype html><html><head><meta name=\\"viewport\\" content=\\"width=device-width,initial-scale=1\\"><link rel=\\"stylesheet\\" href=\\"styles.css\\"></head><body><main id=\\"app\\">Workspace preview</main><script src=\\"app.js\\"></script></body></html>";
            try { Files.write(index.toPath(), starter.getBytes(StandardCharsets.UTF_8)); } catch (Exception ignored) { }
        }
    }

    private File resolve(String raw) throws Exception {
        if (raw == null || raw.trim().isEmpty()) throw new IllegalArgumentException("Workspace path is empty");
        String path = raw.replace('\\', '/');
        if (path.startsWith("/") || path.indexOf(0) >= 0) throw new IllegalArgumentException("Invalid workspace path");
        File file = new File(root, path).getCanonicalFile();
        String base = root.getCanonicalPath() + File.separator;
        if (!file.getPath().equals(root.getCanonicalPath()) && !file.getPath().startsWith(base))
            throw new SecurityException("Workspace path escapes workspace/");
        return file;
    }

    @PluginMethod public void listFiles(PluginCall call) {
        try {
            JSONArray result = new JSONArray();
            walk(root, "", result);
            JSObject out = new JSObject(); out.put("files", result); call.resolve(out);
        } catch (Exception e) { call.reject(e.getMessage(), e); }
    }

    private void walk(File dir, String prefix, JSONArray out) throws Exception {
        File[] children = dir.listFiles();
        if (children == null) return;
        java.util.Arrays.sort(children, (a,b) -> a.getName().compareToIgnoreCase(b.getName()));
        for (File child : children) {
            String rel = prefix.isEmpty() ? child.getName() : prefix + "/" + child.getName();
            JSONObjectCompat.put(out, rel, child.isDirectory());
            if (child.isDirectory()) walk(child, rel, out);
        }
    }

    @PluginMethod public void readFile(PluginCall call) {
        try {
            File file = resolve(call.getString("path"));
            if (!file.isFile()) throw new IllegalArgumentException("Workspace file not found");
            if (file.length() > MAX_FILE_BYTES) throw new IllegalArgumentException("Workspace file exceeds 2 MB");
            JSObject out = new JSObject();
            out.put("path", root.toPath().relativize(file.toPath()).toString().replace(File.separatorChar, '/'));
            out.put("content", new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
            call.resolve(out);
        } catch (Exception e) { call.reject(e.getMessage(), e); }
    }

    @PluginMethod public void writeFile(PluginCall call) {
        try {
            String path = call.getString("path");
            String content = call.getString("content", "");
            byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
            if (bytes.length > MAX_FILE_BYTES) throw new IllegalArgumentException("Workspace file exceeds 2 MB");
            File file = resolve(path);
            File parent = file.getParentFile();
            if (parent != null && !parent.exists() && !parent.mkdirs()) throw new IllegalStateException("Cannot create workspace directory");
            Files.write(file.toPath(), bytes);
            JSObject out = new JSObject(); out.put("saved", true); out.put("path", path); call.resolve(out);
        } catch (Exception e) { call.reject(e.getMessage(), e); }
    }

    @PluginMethod public void renameFile(PluginCall call) {
        try {
            File from = resolve(call.getString("from"));
            File to = resolve(call.getString("to"));
            if (!from.exists()) throw new IllegalArgumentException("Workspace item not found");
            if (to.exists()) throw new IllegalArgumentException("Workspace destination already exists");
            File parent = to.getParentFile();
            if (parent != null && !parent.exists() && !parent.mkdirs()) throw new IllegalStateException("Cannot create workspace directory");
            if (!from.renameTo(to)) throw new IllegalStateException("Could not rename workspace item");
            JSObject out = new JSObject(); out.put("renamed", true); call.resolve(out);
        } catch (Exception e) { call.reject(e.getMessage(), e); }
    }

    @PluginMethod public void deleteFile(PluginCall call) {
        try {
            File file = resolve(call.getString("path"));
            if (!file.exists()) throw new IllegalArgumentException("Workspace item not found");
            if (!deleteTree(file)) throw new IllegalStateException("Could not delete workspace item");
            call.resolve();
        } catch (Exception e) { call.reject(e.getMessage(), e); }
    }

    private boolean deleteTree(File file) {
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) for (File child : children) if (!deleteTree(child)) return false;
        }
        return file.delete();
    }

    private static final class JSONObjectCompat {
        static void put(JSONArray array, String path, boolean directory) throws Exception {
            array.put(new org.json.JSONObject().put("path", path).put("directory", directory));
        }
    }
}
