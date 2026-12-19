package com.app.ai;

import java.util.List;

public record AssistantReply(String language, String text, List<String> quickReplies, DraftView draft) {}
