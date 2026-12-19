package com.agy.apiserver;

import android.content.Context;
import android.util.Log;

import com.agy.util.AtomicFileWriter;
import com.agy.util.IoUtil;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Provider-agnostic conversation store.
 * Conversations keep a single stable identity regardless of how many times
 * the user switches models or deletes servers.
 */
public final class ConversationStore {

    private static final String TAG = "ConversationStore";
    private static final String CONV_FILE = "apiserver_conversations.json";

    public static final class Conversation {
        public String id = "";
        public String title = "Nova conversa";
        public String systemInstruction = "";
        public String lastModelRef = ApiServerStore.NATIVE_GEMINI_DEFAULT;
        public long createdAt = 0L;
        public long updatedAt = 0L;
        public List<NeutralMessage> messages = new ArrayList<>();

        public JSONObject toJson() throws JSONException {
            JSONObject o = new JSONObject();
            o.put("id", id);
            o.put("title", title);
            o.put("systemInstruction", systemInstruction);
            o.put("lastModelRef", lastModelRef);
            o.put("createdAt", createdAt);
            o.put("updatedAt", updatedAt);
            JSONArray arr = new JSONArray();
            for (NeutralMessage m : messages) {
                arr.put(m.toJson());
            }
            o.put("messages", arr);
            return o;
        }

        public static Conversation fromJson(JSONObject o) {
            Conversation c = new Conversation();
            if (o == null) return c;
            c.id = o.optString("id", UUID.randomUUID().toString());
            c.title = o.optString("title", "Nova conversa");
            c.systemInstruction = o.optString("systemInstruction", "");
            c.lastModelRef = o.optString("lastModelRef", ApiServerStore.NATIVE_GEMINI_DEFAULT);
            c.createdAt = o.optLong("createdAt", System.currentTimeMillis());
            c.updatedAt = o.optLong("updatedAt", c.createdAt);
            JSONArray arr = o.optJSONArray("messages");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject mo = arr.optJSONObject(i);
                    if (mo != null) c.messages.add(NeutralMessage.fromJson(mo));
                }
            }
            return c;
        }
    }

    private final File file;
    private final Object lock = new Object();
    private final Map<String, Conversation> conversations = new LinkedHashMap<>();
    private boolean loaded = false;

    public ConversationStore(Context context) {
        this(new File(new File(context.getFilesDir(), ".agy_apiserver"), CONV_FILE));
    }

    ConversationStore(File file) {
        this.file = file;
    }

    public List<Conversation> listConversations() {
        synchronized (lock) {
            ensureLoadedLocked();
            List<Conversation> out = new ArrayList<>();
            for (Conversation c : conversations.values()) {
                out.add(cloneConv(c));
            }
            Collections.sort(out, new Comparator<Conversation>() {
                @Override
                public int compare(Conversation a, Conversation b) {
                    return Long.compare(b.updatedAt, a.updatedAt);
                }
            });
            return out;
        }
    }

    public Conversation getConversation(String id) {
        if (id == null || id.isEmpty()) return null;
        synchronized (lock) {
            ensureLoadedLocked();
            Conversation c = conversations.get(id);
            return c != null ? cloneConv(c) : null;
        }
    }

    public Conversation createConversation(String title, String systemInstruction, String initialModelRef) throws IOException {
        synchronized (lock) {
            ensureLoadedLocked();
            Conversation c = new Conversation();
            c.id = "conv_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
            c.title = (title != null && !title.trim().isEmpty()) ? title.trim() : "Nova conversa";
            c.systemInstruction = systemInstruction != null ? systemInstruction : "";
            c.lastModelRef = (initialModelRef != null && !initialModelRef.isEmpty())
                    ? initialModelRef : ApiServerStore.NATIVE_GEMINI_DEFAULT;
            c.createdAt = System.currentTimeMillis();
            c.updatedAt = c.createdAt;
            conversations.put(c.id, c);
            persistLocked();
            return cloneConv(c);
        }
    }

    public Conversation getOrCreate(String conversationId, String initialModelRef) throws IOException {
        if (conversationId != null && !conversationId.trim().isEmpty()) {
            Conversation existing = getConversation(conversationId.trim());
            if (existing != null) return existing;
        }
        return createConversation("Nova conversa", "", initialModelRef);
    }

    public void appendMessage(String conversationId, NeutralMessage message, String currentModelRef) throws IOException {
        synchronized (lock) {
            ensureLoadedLocked();
            Conversation c = conversations.get(conversationId);
            if (c == null) {
                throw new IOException("conversation not found: " + conversationId);
            }
            if (message.id == null || message.id.isEmpty()) {
                message.id = "msg_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
            }
            if (message.timestamp <= 0L) {
                message.timestamp = System.currentTimeMillis();
            }
            // Prevent duplicate insertion of the exact same message id
            for (NeutralMessage existing : c.messages) {
                if (message.id.equals(existing.id)) {
                    return;
                }
            }
            c.messages.add(message);
            c.updatedAt = System.currentTimeMillis();
            if (currentModelRef != null && !currentModelRef.isEmpty()) {
                c.lastModelRef = currentModelRef;
            }
            if ("Nova conversa".equals(c.title) && "user".equals(message.role) && message.content != null) {
                String clean = message.content.trim().replaceAll("\\s+", " ");
                if (!clean.isEmpty()) {
                    c.title = clean.length() > 48 ? clean.substring(0, 48) + "…" : clean;
                }
            }
            persistLocked();
        }
    }

    public void updateModelSelection(String conversationId, String newModelRef) throws IOException {
        synchronized (lock) {
            ensureLoadedLocked();
            Conversation c = conversations.get(conversationId);
            if (c == null) return;
            c.lastModelRef = newModelRef;
            c.updatedAt = System.currentTimeMillis();
            persistLocked();
        }
    }

    public void updateSystemInstruction(String conversationId, String systemInstruction) throws IOException {
        synchronized (lock) {
            ensureLoadedLocked();
            Conversation c = conversations.get(conversationId);
            if (c == null) return;
            c.systemInstruction = systemInstruction != null ? systemInstruction : "";
            c.updatedAt = System.currentTimeMillis();
            persistLocked();
        }
    }

    public boolean deleteConversation(String conversationId) throws IOException {
        synchronized (lock) {
            ensureLoadedLocked();
            if (conversations.remove(conversationId) == null) return false;
            persistLocked();
            return true;
        }
    }

    private Conversation cloneConv(Conversation c) {
        try {
            return Conversation.fromJson(c.toJson());
        } catch (JSONException e) {
            return c;
        }
    }

    private void ensureLoadedLocked() {
        if (loaded) return;
        loaded = true;
        if (!file.isFile() || file.length() == 0) return;
        try (FileInputStream fis = new FileInputStream(file)) {
            String raw = IoUtil.readAll(fis, "UTF-8").trim();
            if (raw.isEmpty()) return;
            JSONObject root = new JSONObject(raw);
            JSONArray arr = root.optJSONArray("conversations");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject co = arr.optJSONObject(i);
                    if (co != null) {
                        Conversation c = Conversation.fromJson(co);
                        conversations.put(c.id, c);
                    }
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "failed to load conversations: " + e.getMessage());
        }
    }

    private void persistLocked() throws IOException {
        try {
            File parent = file.getParentFile();
            if (parent != null && !parent.exists()) {
                parent.mkdirs();
            }
            JSONObject root = new JSONObject();
            root.put("schema", 1);
            JSONArray arr = new JSONArray();
            for (Conversation c : conversations.values()) {
                arr.put(c.toJson());
            }
            root.put("conversations", arr);
            AtomicFileWriter.writeText(file, root.toString(2) + "\n");
        } catch (JSONException je) {
            throw new IOException("failed to serialize conversations", je);
        }
    }
}
