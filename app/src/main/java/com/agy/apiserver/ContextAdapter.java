package com.agy.apiserver;

import java.util.ArrayList;
import java.util.List;

/**
 * Adapts neutral conversation history to any target model's context window
 * and capabilities without silently dropping instructions or attachments.
 */
public final class ContextAdapter {

    public static final class AdaptedContext {
        public String systemInstruction = "";
        public List<NeutralMessage> messages = new ArrayList<>();
        public int totalOriginalMessages;
        public int includedMessages;
        public boolean compacted;
        public int omittedMessages;
        public boolean unsupportedImagesDowngraded;
        public String warningMessage = "";
    }

    private ContextAdapter() {
    }

    /**
     * Prepares a provider-ready slice of neutral messages for {@code targetModel}.
     * Always preserves system instructions and the latest user turn, compacts older
     * turns transparently when contextWindow is smaller than history, and reports
     * any limitation explicitly in {@link AdaptedContext#warningMessage}.
     */
    public static AdaptedContext prepare(ConversationStore.Conversation conversation,
                                         ModelCapabilities targetCaps) {
        AdaptedContext out = new AdaptedContext();
        if (conversation == null) return out;
        out.systemInstruction = conversation.systemInstruction != null ? conversation.systemInstruction : "";
        List<NeutralMessage> all = conversation.messages != null ? conversation.messages : new ArrayList<>();
        out.totalOriginalMessages = all.size();
        if (all.isEmpty()) return out;

        boolean allowImageData = targetCaps != null
                && targetCaps.imageInput == ModelCapabilities.State.SUPPORTED;
        int maxContextTokens = (targetCaps != null && targetCaps.contextWindow > 0)
                ? targetCaps.contextWindow : 0;
        // Reserve 25% of context window (min 512 tokens) for model response generation.
        int inputBudget = maxContextTokens > 0
                ? Math.max(256, maxContextTokens - Math.max(512, maxContextTokens / 4))
                : Integer.MAX_VALUE;

        int systemTokens = out.systemInstruction.isEmpty() ? 0 : Math.max(8, out.systemInstruction.length() / 4);
        int remainingBudget = Math.max(128, inputBudget - systemTokens);

        List<NeutralMessage> selectedRev = new ArrayList<>();
        int usedTokens = 0;
        int omitted = 0;

        for (int i = all.size() - 1; i >= 0; i--) {
            NeutralMessage orig = all.get(i);
            NeutralMessage sanitized = adaptMessageForCapabilities(orig, allowImageData, out);
            int cost = sanitized.estimateTokens();
            boolean isLatest = (i == all.size() - 1);
            if (!isLatest && usedTokens + cost > remainingBudget) {
                omitted = i + 1;
                break;
            }
            selectedRev.add(sanitized);
            usedTokens += cost;
        }

        List<NeutralMessage> ordered = new ArrayList<>();
        if (omitted > 0) {
            out.compacted = true;
            out.omittedMessages = omitted;
            // Build a concise factual summary of omitted earlier turns so context is not silently lost.
            StringBuilder summary = new StringBuilder();
            summary.append("[Resumo compacto de ").append(omitted)
                    .append(" mensagens anteriores omitidas por limite de janela de contexto]:\n");
            int summaryChars = 0;
            int maxSummaryChars = Math.min(1200, Math.max(240, remainingBudget));
            for (int i = 0; i < omitted && summaryChars < maxSummaryChars; i++) {
                NeutralMessage m = all.get(i);
                String snippet = (m.content != null ? m.content : "").replaceAll("\\s+", " ").trim();
                if (snippet.length() > 140) snippet = snippet.substring(0, 140) + "…";
                String line = "- " + m.role + ": " + snippet + "\n";
                summary.append(line);
                summaryChars += line.length();
            }
            NeutralMessage summaryMsg = new NeutralMessage();
            summaryMsg.id = "ctx_summary";
            summaryMsg.role = "user";
            summaryMsg.content = summary.toString().trim();
            ordered.add(summaryMsg);
        }

        for (int i = selectedRev.size() - 1; i >= 0; i--) {
            ordered.add(selectedRev.get(i));
        }
        out.messages = ordered;
        out.includedMessages = selectedRev.size();

        List<String> warnings = new ArrayList<>();
        if (out.compacted) {
            warnings.add("Janela de contexto menor (" + maxContextTokens
                    + " tokens): " + out.includedMessages + " de " + out.totalOriginalMessages
                    + " mensagens enviadas integralmente; " + out.omittedMessages
                    + " mensagens anteriores foram compactadas em resumo.");
        }
        if (out.unsupportedImagesDowngraded) {
            warnings.add("O modelo selecionado não possui entrada de imagem verificada; anexos de imagem foram enviados apenas como referência textual.");
        }
        if (!warnings.isEmpty()) {
            out.warningMessage = String.join(" ", warnings);
        }
        return out;
    }

    private static NeutralMessage adaptMessageForCapabilities(NeutralMessage orig,
                                                              boolean allowImageData,
                                                              AdaptedContext report) {
        NeutralMessage copy = new NeutralMessage();
        copy.id = orig.id;
        copy.role = orig.role;
        copy.timestamp = orig.timestamp;
        copy.providerId = orig.providerId;
        copy.serverId = orig.serverId;
        copy.modelId = orig.modelId;
        copy.modelDisplayName = orig.modelDisplayName;
        copy.toolRecords = new ArrayList<>(orig.toolRecords);

        StringBuilder content = new StringBuilder(orig.content != null ? orig.content : "");
        if (orig.attachments != null && !orig.attachments.isEmpty()) {
            for (NeutralMessage.Attachment att : orig.attachments) {
                if (att.isImage() && allowImageData && att.base64Data != null && !att.base64Data.isEmpty()) {
                    copy.attachments.add(att);
                } else {
                    if (att.isImage()) {
                        report.unsupportedImagesDowngraded = true;
                    }
                    if (content.length() > 0) content.append("\n");
                    content.append("[Anexo: ").append(att.name)
                            .append(" (").append(att.mimeType).append(")");
                    if (att.path != null && !att.path.isEmpty()) {
                        content.append(" path=").append(att.path);
                    }
                    content.append("]");
                    if (att.textExcerpt != null && !att.textExcerpt.isEmpty()) {
                        content.append("\n").append(att.textExcerpt);
                    }
                }
            }
        }
        if (orig.toolRecords != null && !orig.toolRecords.isEmpty()) {
            for (NeutralMessage.ToolRecord tr : orig.toolRecords) {
                if (content.length() > 0) content.append("\n");
                content.append("[Resultado de ferramenta ").append(tr.toolName).append("]: ")
                        .append(tr.resultText);
            }
        }
        copy.content = content.toString();
        return copy;
    }
}
