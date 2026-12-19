package com.agy.provider;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.graphics.Point;
import android.net.Uri;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import android.provider.DocumentsContract.Root;
import android.provider.DocumentsProvider;
import android.webkit.MimeTypeMap;

import com.agy.oauth.OAuthConstants;
import com.agy.util.PathSafety;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Storage Access Framework provider that exposes the Antigravity HOME
 * ({@code getFilesDir()}) to other apps through {@code content://} URIs.
 *
 * <p>The provider is exported but guarded by {@code android.permission.MANAGE_DOCUMENTS},
 * which only the system DocumentsUI holds. Third-party apps never talk to it
 * directly: the user picks a file or folder in the system picker
 * ({@code ACTION_OPEN_DOCUMENT} / {@code ACTION_OPEN_DOCUMENT_TREE}) and the system
 * grants that app a URI permission for exactly what was picked.</p>
 *
 * <p>Security hardening:</p>
 * <ul>
 *   <li>Internal runtime/UI trees ({@code runtime/}, {@code web/}, {@code logs/}),
 *       daemon IPC/CSRF metadata ({@code .gemini/antigravity-app/daemon},
 *       {@code .gemini/runtime}), OAuth &amp; plugin credential stores
 *       ({@code .gemini/jetski-standalone-oauth-token}, {@code plugin_data/}),
 *       and key directories ({@code .ssh/}, {@code .keys/}, {@code .android/})
 *       are never exposed, including via symlinks or direct document IDs.</li>
 *   <li>Sensitive credential filenames and keystore extensions matching
 *       {@code BackupManager} ({@code token.json}, {@code credentials.json},
 *       {@code signing.env}, {@code .netrc}, SSH/ADB keys, {@code *.jks},
 *       {@code *.keystore}, {@code *.p12}, {@code *.pfx}, {@code csrf_token})
 *       are blocked at any depth.</li>
 *   <li>HOME itself, top-level {@code usr/}, and ancestor directories holding
 *       blocked trees ({@code .gemini/}, {@code .gemini/antigravity-app/})
 *       cannot be renamed, moved, or deleted as folders while their exposed
 *       contents remain editable.</li>
 * </ul>
 */
public final class AgyDocumentsProvider extends DocumentsProvider {

    private static final String ROOT_ID = "agy_home";
    private static final String ALL_MIME_TYPES = "*/*";
    private static final int MAX_SEARCH_RESULTS = 50;
    private static final int MAX_SEARCH_VISITED = 2500;
    private static final long MAX_THUMBNAIL_BYTES = 20L * 1024L * 1024L;

    /** Lowercase HOME-relative path prefixes that must never be exposed. */
    private static final Set<String> BLOCKED_REL_PREFIXES;

    /** Lowercase top-level folders protected from rename/move/delete as a whole. */
    private static final Set<String> PROTECTED_TOP_DIRS = Collections.unmodifiableSet(
            new HashSet<>(Arrays.asList("usr"))
    );

    /** Lowercase top-level folders skipped during recursive search to avoid Binder stalls. */
    private static final Set<String> SEARCH_SKIP_TOP_DIRS = Collections.unmodifiableSet(
            new HashSet<>(Arrays.asList("usr"))
    );

    /** Lowercase sensitive basenames blocked at any depth (aligned with BackupManager). */
    private static final Set<String> BLOCKED_BASENAMES = Collections.unmodifiableSet(
            new HashSet<>(Arrays.asList(
                    "token.json",
                    "tokens.json",
                    "credentials.json",
                    "signing.env",
                    ".netrc",
                    "adbkey",
                    "adbkey.pub",
                    "id_rsa",
                    "id_ed25519",
                    "csrf_token",
                    "apiserver_vault.json",
                    "apiserver_config.json"
            ))
    );

    /** Lowercase sensitive file extensions blocked at any depth (aligned with BackupManager). */
    private static final String[] BLOCKED_EXTENSIONS = {
            ".jks",
            ".keystore",
            ".p12",
            ".pfx",
            ".agy_restore_tmp"
    };

    static {
        Set<String> s = new HashSet<>();
        s.add((OAuthConstants.TOKEN_DIR + "/" + OAuthConstants.TOKEN_NAME).toLowerCase(Locale.US));
        s.add("runtime");
        s.add("web");
        s.add("logs");
        s.add(".gemini/runtime");
        s.add(".gemini/antigravity-app/daemon");
        s.add(".gemini/antigravity-app/plugin_data");
        s.add(".gemini/antigravity/plugin_data");
        s.add(".ssh");
        s.add(".keys");
        s.add(".android");
        s.add(".agy_apiserver");
        s.add(".agy_apiserver_vault");
        BLOCKED_REL_PREFIXES = Collections.unmodifiableSet(s);
    }

    private static final String[] DEFAULT_ROOT_PROJECTION = {
            Root.COLUMN_ROOT_ID, Root.COLUMN_MIME_TYPES, Root.COLUMN_FLAGS, Root.COLUMN_ICON,
            Root.COLUMN_TITLE, Root.COLUMN_SUMMARY, Root.COLUMN_DOCUMENT_ID,
            Root.COLUMN_AVAILABLE_BYTES
    };

    private static final String[] DEFAULT_DOCUMENT_PROJECTION = {
            Document.COLUMN_DOCUMENT_ID, Document.COLUMN_MIME_TYPE, Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_LAST_MODIFIED, Document.COLUMN_FLAGS, Document.COLUMN_SIZE
    };

    private File baseDir;

    @Override
    public boolean onCreate() {
        Context ctx = getContext();
        if (ctx == null) {
            return false;
        }
        baseDir = ctx.getFilesDir();
        return true;
    }

    // ---------------------------------------------------------------- roots

    @Override
    public Cursor queryRoots(String[] projection) {
        MatrixCursor result = new MatrixCursor(projection != null ? projection : DEFAULT_ROOT_PROJECTION);
        Context ctx = getContext();
        String appName = "Antigravity";
        int iconRes = 0;
        if (ctx != null && ctx.getApplicationInfo() != null) {
            if (ctx.getPackageManager() != null) {
                CharSequence label = ctx.getApplicationInfo().loadLabel(ctx.getPackageManager());
                if (label != null && label.length() > 0) {
                    appName = label.toString();
                }
            }
            iconRes = ctx.getApplicationInfo().icon;
        }

        MatrixCursor.RowBuilder row = result.newRow();
        row.add(Root.COLUMN_ROOT_ID, ROOT_ID);
        row.add(Root.COLUMN_DOCUMENT_ID, docIdForFile(baseDir));
        row.add(Root.COLUMN_SUMMARY, null);
        row.add(Root.COLUMN_FLAGS, Root.FLAG_SUPPORTS_CREATE
                | Root.FLAG_SUPPORTS_SEARCH
                | Root.FLAG_SUPPORTS_IS_CHILD
                | Root.FLAG_LOCAL_ONLY);
        row.add(Root.COLUMN_TITLE, appName);
        row.add(Root.COLUMN_MIME_TYPES, ALL_MIME_TYPES);
        row.add(Root.COLUMN_AVAILABLE_BYTES, baseDir.getFreeSpace());
        row.add(Root.COLUMN_ICON, iconRes);
        return result;
    }

    // ------------------------------------------------------------ documents

    @Override
    public Cursor queryDocument(String documentId, String[] projection) throws FileNotFoundException {
        MatrixCursor result = new MatrixCursor(projection != null ? projection : DEFAULT_DOCUMENT_PROJECTION);
        includeFile(result, documentId, null);
        return result;
    }

    @Override
    public Cursor queryChildDocuments(String parentDocumentId, String[] projection, String sortOrder)
            throws FileNotFoundException {
        MatrixCursor result = new MatrixCursor(projection != null ? projection : DEFAULT_DOCUMENT_PROJECTION);
        File parent = fileForDocId(parentDocumentId);
        File[] children = parent.listFiles();
        if (children != null) {
            for (File file : children) {
                if (isExposed(file)) {
                    includeFile(result, null, file);
                }
            }
        }
        Context ctx = getContext();
        if (ctx != null) {
            result.setNotificationUri(ctx.getContentResolver(),
                    DocumentsContract.buildChildDocumentsUri(getAuthority(), docIdForFile(parent)));
        }
        return result;
    }

    @Override
    public Cursor querySearchDocuments(String rootId, String query, String[] projection)
            throws FileNotFoundException {
        if (!ROOT_ID.equals(rootId)) {
            throw new FileNotFoundException("Unknown root: " + rootId);
        }
        MatrixCursor result = new MatrixCursor(projection != null ? projection : DEFAULT_DOCUMENT_PROJECTION);
        String needle = query == null ? "" : query.toLowerCase(Locale.ROOT);
        File canonicalBase;
        try {
            canonicalBase = baseDir.getCanonicalFile();
        } catch (IOException e) {
            throw new FileNotFoundException("Cannot resolve base directory: " + e.getMessage());
        }
        Deque<File> pending = new ArrayDeque<>();
        pending.add(canonicalBase);
        int visited = 0;
        while (!pending.isEmpty() && result.getCount() < MAX_SEARCH_RESULTS && visited < MAX_SEARCH_VISITED) {
            File dir = pending.removeFirst();
            File[] children = dir.listFiles();
            if (children == null) {
                continue;
            }
            for (File file : children) {
                if (++visited > MAX_SEARCH_VISITED) {
                    break;
                }
                if (!isExposed(file)) {
                    continue;
                }
                if (file.isDirectory() && !isSymlink(file)) {
                    if (!isSearchSkippedDir(canonicalBase, file)) {
                        pending.add(file);
                    }
                }
                if (file.getName().toLowerCase(Locale.ROOT).contains(needle)) {
                    includeFile(result, null, file);
                    if (result.getCount() >= MAX_SEARCH_RESULTS) {
                        break;
                    }
                }
            }
        }
        return result;
    }

    @Override
    public boolean isChildDocument(String parentDocumentId, String documentId) {
        try {
            File parent = fileForDocId(parentDocumentId);
            File child = fileForDocId(documentId);
            return PathSafety.isInside(parent, child);
        } catch (IOException e) {
            return false;
        }
    }

    @Override
    public String getDocumentType(String documentId) throws FileNotFoundException {
        return getMimeType(fileForDocId(documentId));
    }

    @Override
    public ParcelFileDescriptor openDocument(String documentId, String mode, CancellationSignal signal)
            throws FileNotFoundException {
        if (signal != null) {
            signal.throwIfCanceled();
        }
        File file = fileForDocId(documentId);
        if (file.isDirectory()) {
            throw new FileNotFoundException("Is a directory: " + documentId);
        }
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.parseMode(mode));
    }

    @Override
    public AssetFileDescriptor openDocumentThumbnail(String documentId, Point sizeHint,
                                                     CancellationSignal signal) throws FileNotFoundException {
        if (signal != null) {
            signal.throwIfCanceled();
        }
        File file = fileForDocId(documentId);
        if (file.isDirectory()) {
            throw new FileNotFoundException("Is a directory: " + documentId);
        }
        if (!getMimeType(file).startsWith("image/")) {
            throw new FileNotFoundException("Thumbnails only supported for images: " + file.getName());
        }
        long length = file.length();
        if (length <= 0 || length > MAX_THUMBNAIL_BYTES) {
            throw new FileNotFoundException("Image size not supported for thumbnail: " + file.getName());
        }
        ParcelFileDescriptor pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
        return new AssetFileDescriptor(pfd, 0, length);
    }

    // --------------------------------------------------------------- writes

    @Override
    public String createDocument(String parentDocumentId, String mimeType, String displayName)
            throws FileNotFoundException {
        File parent = fileForDocId(parentDocumentId);
        if (!parent.isDirectory()) {
            throw new FileNotFoundException("Parent is not a directory: " + parentDocumentId);
        }
        File target = uniqueChild(parent, sanitizeName(displayName));
        assertExposed(target);
        try {
            boolean ok = Document.MIME_TYPE_DIR.equals(mimeType) ? target.mkdir() : target.createNewFile();
            if (!ok) {
                throw new FileNotFoundException("Failed to create " + target.getName());
            }
        } catch (IOException e) {
            throw new FileNotFoundException("Failed to create " + target.getName() + ": " + e.getMessage());
        }
        notifyParentChanged(parent);
        return docIdForFile(target);
    }

    @Override
    public String renameDocument(String documentId, String displayName) throws FileNotFoundException {
        File file = fileForDocId(documentId);
        assertNotProtected(file);
        File parent = file.getParentFile();
        if (parent == null) {
            throw new FileNotFoundException("Missing parent for " + documentId);
        }
        File target = uniqueChild(parent, sanitizeName(displayName));
        assertExposed(target);
        if (!file.renameTo(target)) {
            throw new FileNotFoundException("Failed to rename " + documentId);
        }
        notifyParentChanged(parent);
        return docIdForFile(target);
    }

    @Override
    public void deleteDocument(String documentId) throws FileNotFoundException {
        File file = fileForDocId(documentId);
        assertNotProtected(file);
        File parent = file.getParentFile();
        if (!deleteRecursively(file)) {
            throw new FileNotFoundException("Failed to delete " + documentId);
        }
        notifyParentChanged(parent);
    }

    @Override
    public String copyDocument(String sourceDocumentId, String targetParentDocumentId)
            throws FileNotFoundException {
        File source = fileForDocId(sourceDocumentId);
        File parent = targetDirFor(source, targetParentDocumentId);
        File target = uniqueChild(parent, source.getName());
        assertExposed(target);
        try {
            copyRecursively(source, target);
        } catch (IOException e) {
            deleteRecursively(target);
            throw new FileNotFoundException("Failed to copy " + source.getName() + ": " + e.getMessage());
        }
        notifyParentChanged(parent);
        return docIdForFile(target);
    }

    @Override
    public String moveDocument(String sourceDocumentId, String sourceParentDocumentId,
                               String targetParentDocumentId) throws FileNotFoundException {
        File source = fileForDocId(sourceDocumentId);
        assertNotProtected(source);
        File sourceParent = source.getParentFile();
        File parent = targetDirFor(source, targetParentDocumentId);
        File target = uniqueChild(parent, source.getName());
        assertExposed(target);
        if (!source.renameTo(target)) {
            // Different mount point: fall back to copy + delete.
            try {
                copyRecursively(source, target);
            } catch (IOException e) {
                deleteRecursively(target);
                throw new FileNotFoundException("Failed to move " + source.getName() + ": " + e.getMessage());
            }
            if (!deleteRecursively(source)) {
                throw new FileNotFoundException("Copied but failed to remove original: " + source.getName());
            }
        }
        notifyParentChanged(sourceParent);
        notifyParentChanged(parent);
        return docIdForFile(target);
    }

    /** Validates a copy/move destination and blocks copying a folder into itself. */
    private File targetDirFor(File source, String targetParentDocumentId) throws FileNotFoundException {
        File parent = fileForDocId(targetParentDocumentId);
        if (!parent.isDirectory()) {
            throw new FileNotFoundException("Target is not a directory: " + targetParentDocumentId);
        }
        try {
            if (source.isDirectory() && PathSafety.isInside(source, parent)) {
                throw new FileNotFoundException("Cannot copy/move a folder into itself");
            }
        } catch (IOException e) {
            throw new FileNotFoundException(e.getMessage());
        }
        return parent;
    }

    // -------------------------------------------------------------- helpers

    private String getAuthority() {
        Context ctx = getContext();
        return (ctx != null ? ctx.getPackageName() : "com.agy") + ".documents";
    }

    private void notifyParentChanged(File parent) {
        Context ctx = getContext();
        if (ctx == null || parent == null) {
            return;
        }
        Uri uri = DocumentsContract.buildChildDocumentsUri(getAuthority(), docIdForFile(parent));
        ctx.getContentResolver().notifyChange(uri, null);
    }

    private static String docIdForFile(File file) {
        return file.getAbsolutePath();
    }

    /**
     * Resolves a document id to a file, rejecting anything outside HOME or inside a
     * blocked tree. Canonical paths are compared so {@code ..} and symlinks cannot
     * escape the sandbox.
     */
    private File fileForDocId(String docId) throws FileNotFoundException {
        if (docId == null) {
            throw new FileNotFoundException("Null document id");
        }
        File file = new File(docId);
        assertExposed(file);
        if (!file.exists()) {
            throw new FileNotFoundException("Missing document: " + docId);
        }
        return file;
    }

    /**
     * HOME itself, {@code usr/}, and any ancestor folder that contains a hidden
     * credential or internal daemon tree (e.g. {@code .gemini},
     * {@code .gemini/antigravity-app}) cannot be renamed, moved, or deleted as a
     * whole. Their exposed children remain editable.
     */
    private void assertNotProtected(File file) throws FileNotFoundException {
        assertExposed(file);
        try {
            File canonical = file.getCanonicalFile();
            File base = baseDir.getCanonicalFile();
            if (canonical.equals(base)) {
                throw new FileNotFoundException("HOME root is protected");
            }
            String lower = toLowerRelPath(base, canonical);
            if (PROTECTED_TOP_DIRS.contains(lower)) {
                throw new FileNotFoundException("Protected folder: " + file.getName());
            }
            for (String blocked : BLOCKED_REL_PREFIXES) {
                if (blocked.equals(lower) || blocked.startsWith(lower + "/")) {
                    throw new FileNotFoundException("Protected folder: " + file.getName());
                }
            }
        } catch (IOException e) {
            throw new FileNotFoundException(e.getMessage());
        }
    }

    private boolean isProtected(File file) {
        try {
            assertNotProtected(file);
            return false;
        } catch (FileNotFoundException e) {
            return true;
        }
    }

    private void assertExposed(File file) throws FileNotFoundException {
        if (!isExposed(file)) {
            throw new FileNotFoundException("Access denied: " + file.getName());
        }
    }

    private boolean isExposed(File file) {
        if (baseDir == null || file == null) {
            return false;
        }
        if (isBlockedName(file.getName().toLowerCase(Locale.US))) {
            return false;
        }
        try {
            File canonical = file.getCanonicalFile();
            File base = baseDir.getCanonicalFile();
            if (!PathSafety.isInside(base, canonical)) {
                return false;
            }
            if (canonical.equals(base)) {
                return true;
            }
            String lower = toLowerRelPath(base, canonical);
            for (String blocked : BLOCKED_REL_PREFIXES) {
                if (lower.equals(blocked) || lower.startsWith(blocked + "/")) {
                    return false;
                }
            }
            int slash = lower.lastIndexOf('/');
            String baseName = slash >= 0 ? lower.substring(slash + 1) : lower;
            return !isBlockedName(baseName);
        } catch (IOException e) {
            return false;
        }
    }

    private static boolean isBlockedName(String lowerName) {
        if (BLOCKED_BASENAMES.contains(lowerName)) {
            return true;
        }
        for (String ext : BLOCKED_EXTENSIONS) {
            if (lowerName.endsWith(ext)) {
                return true;
            }
        }
        return false;
    }

    private static String toLowerRelPath(File canonicalBase, File canonicalFile) {
        String basePath = canonicalBase.getPath();
        String filePath = canonicalFile.getPath();
        int prefixLen = basePath.endsWith(File.separator) ? basePath.length() : basePath.length() + 1;
        return filePath.substring(prefixLen).replace(File.separatorChar, '/').toLowerCase(Locale.US);
    }

    private static boolean isSearchSkippedDir(File canonicalBase, File dir) {
        try {
            File canonical = dir.getCanonicalFile();
            if (!PathSafety.isInside(canonicalBase, canonical) || canonical.equals(canonicalBase)) {
                return false;
            }
            String lower = toLowerRelPath(canonicalBase, canonical);
            return SEARCH_SKIP_TOP_DIRS.contains(lower);
        } catch (IOException e) {
            return true;
        }
    }

    private void includeFile(MatrixCursor result, String docId, File file) throws FileNotFoundException {
        if (docId == null) {
            docId = docIdForFile(file);
        } else {
            file = fileForDocId(docId);
        }

        int flags = 0;
        if (file.isDirectory()) {
            if (file.canWrite()) {
                flags |= Document.FLAG_DIR_SUPPORTS_CREATE;
            }
        } else if (file.canWrite()) {
            flags |= Document.FLAG_SUPPORTS_WRITE;
        }
        if (!file.equals(baseDir)) {
            flags |= Document.FLAG_SUPPORTS_COPY;
            if (!isProtected(file) && file.getParentFile() != null && file.getParentFile().canWrite()) {
                flags |= Document.FLAG_SUPPORTS_DELETE | Document.FLAG_SUPPORTS_RENAME
                        | Document.FLAG_SUPPORTS_MOVE;
            }
        }

        String mimeType = getMimeType(file);
        if (!file.isDirectory() && mimeType.startsWith("image/") && file.length() > 0
                && file.length() <= MAX_THUMBNAIL_BYTES) {
            flags |= Document.FLAG_SUPPORTS_THUMBNAIL;
        }

        String displayName = file.equals(baseDir) ? "home" : file.getName();

        MatrixCursor.RowBuilder row = result.newRow();
        row.add(Document.COLUMN_DOCUMENT_ID, docId);
        row.add(Document.COLUMN_DISPLAY_NAME, displayName);
        row.add(Document.COLUMN_SIZE, file.isDirectory() ? null : file.length());
        row.add(Document.COLUMN_MIME_TYPE, mimeType);
        row.add(Document.COLUMN_LAST_MODIFIED, file.lastModified());
        row.add(Document.COLUMN_FLAGS, flags);
        row.add(Document.COLUMN_ICON, null);
    }

    private static String getMimeType(File file) {
        if (file.isDirectory()) {
            return Document.MIME_TYPE_DIR;
        }
        String name = file.getName();
        int dot = name.lastIndexOf('.');
        if (dot >= 0) {
            String ext = name.substring(dot + 1).toLowerCase(Locale.ROOT);
            String mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
            if (mime != null) {
                return mime;
            }
        }
        return "application/octet-stream";
    }

    private static String sanitizeName(String name) throws FileNotFoundException {
        if (name == null) {
            throw new FileNotFoundException("Empty name");
        }
        String clean = name.replace('/', '_').replace('\0', '_').trim();
        if (clean.isEmpty() || ".".equals(clean) || "..".equals(clean)) {
            throw new FileNotFoundException("Invalid name: " + name);
        }
        return clean;
    }

    /** Returns {@code parent/name}, or {@code parent/name (n)} if it already exists. */
    private static File uniqueChild(File parent, String name) {
        File file = new File(parent, name);
        if (!file.exists()) {
            return file;
        }
        int dot = name.lastIndexOf('.');
        String stem = dot > 0 ? name.substring(0, dot) : name;
        String ext = dot > 0 ? name.substring(dot) : "";
        for (int i = 1; i < 1000; i++) {
            file = new File(parent, stem + " (" + i + ")" + ext);
            if (!file.exists()) {
                return file;
            }
        }
        return new File(parent, stem + " (" + System.currentTimeMillis() + ")" + ext);
    }

    private static boolean isSymlink(File file) {
        try {
            File parent = file.getParentFile();
            File resolvedParent = parent == null ? null : parent.getCanonicalFile();
            File candidate = resolvedParent == null ? file : new File(resolvedParent, file.getName());
            return !candidate.getCanonicalFile().equals(candidate.getAbsoluteFile());
        } catch (IOException e) {
            return true;
        }
    }

    /** Copies a file or tree; hidden entries and symlinked directories are never copied. */
    private void copyRecursively(File source, File target) throws IOException {
        if (!isExposed(source)) {
            return;
        }
        if (source.isDirectory()) {
            if (!target.mkdir() && !target.isDirectory()) {
                throw new IOException("mkdir failed: " + target.getName());
            }
            if (isSymlink(source)) {
                return;
            }
            File[] children = source.listFiles();
            if (children != null) {
                for (File child : children) {
                    copyRecursively(child, new File(target, child.getName()));
                }
            }
            return;
        }
        byte[] buf = new byte[64 * 1024];
        try (InputStream in = new FileInputStream(source);
             OutputStream out = new FileOutputStream(target)) {
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
        }
        target.setLastModified(source.lastModified());
        if (source.canExecute()) {
            target.setExecutable(true, false);
        }
    }

    /** Deletes a tree without following symlinks or deleting hidden security files. */
    private boolean deleteRecursively(File file) {
        if (!isExposed(file)) {
            return false;
        }
        if (file.isDirectory() && !isSymlink(file)) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) {
                    if (!deleteRecursively(child)) {
                        return false;
                    }
                }
            }
        }
        return file.delete();
    }
}
