package com.app.ai;

import com.app.shared.Money;
import java.util.UUID;

public record DraftLine(UUID itemId, String name, int quantity, Money unitPrice) {}
