# External File Access (DocumentsProvider)

Antigravity exposes its HOME directory (`getFilesDir()`) to other apps through the
Android **Storage Access Framework (SAF)**. On non-root phones and tablets, this lets
you browse and edit `workspace/`, plugins (`.gemini/config/plugins`), skills,
`mcp_config.json`, artifacts, and files inside `usr/` from any SAF-aware file manager
or external code editor (e.g. Material Files, Files by Google, Acode).

- Provider: `com.agy.provider.AgyDocumentsProvider`
- Authority: `com.agy.documents` (`com.agy.dev.documents` in `--dev` builds)
- Root id: `agy_home`

## Supported operations

List, bounded search (filename, up to 50 results / 2,500 visited entries, skipping `usr/`),
open read/write, create file/folder, rename, delete, **copy**, **move**, live directory
change notifications, and image thumbnails (for `image/*` files up to 20 MB).

## Security model

- The provider is exported but protected by `android.permission.MANAGE_DOCUMENTS`, which
  only the system DocumentsUI holds. Third-party apps cannot query it directly; they
  receive a URI permission only for the specific file or folder the user chooses in the
  system picker.
- **Strictly excluded paths** (hidden from listings, denied by document ID including via
  symlinks, and skipped during recursive copies/deletes):
  - `runtime/`, `web/`, `logs/` (internal binaries, glibc, WebView UI assets, internal logs)
  - `.gemini/jetski-standalone-oauth-token` (OAuth session token)
  - `.gemini/runtime/`, `.gemini/antigravity-app/daemon/` (active daemon ports & `csrf_token`)
  - `.gemini/antigravity-app/plugin_data/`, `.gemini/antigravity/plugin_data/` (plugin auth state)
  - `.ssh/`, `.keys/`, `.android/` (SSH, signing, and ADB RSA keys)
  - Sensitive credential basenames and keystore extensions at any depth: `token.json`,
    `tokens.json`, `credentials.json`, `signing.env`, `.netrc`, `adbkey`, `adbkey.pub`,
    `id_rsa`, `id_ed25519`, `csrf_token`, `*.jks`, `*.keystore`, `*.p12`, `*.pfx`,
    `*.agy_restore_tmp`
- **Protected folders:** HOME itself, top-level `usr/`, `.gemini/`, and
  `.gemini/antigravity-app/` cannot be renamed, moved, or deleted as whole folders
  (preventing accidental logout or toolchain wipe), while their exposed children
  (such as `workspace/`, `.gemini/config/`, `.gemini/antigravity-app/brain/`) remain
  fully editable.

## From the device

Open Android's **Files** app (or any SAF-aware file manager/editor such as Material Files
or Acode), open the navigation sidebar, and select **Antigravity**.

## From another app

```java
// Pick a single file
Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
i.addCategory(Intent.CATEGORY_OPENABLE);
i.setType("*/*");
startActivityForResult(i, REQ_PICK);

// Or grant access to a whole folder
Intent t = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
startActivityForResult(t, REQ_TREE);

// In onActivityResult:
Uri uri = data.getData();
getContentResolver().takePersistableUriPermission(uri,
        Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
try (InputStream in = getContentResolver().openInputStream(uri)) {
    // read the content
}
```
