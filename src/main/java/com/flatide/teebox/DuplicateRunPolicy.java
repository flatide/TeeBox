package com.flatide.teebox;

import com.google.gson.annotations.SerializedName;

public enum DuplicateRunPolicy {
    @SerializedName("reject") REJECT,
    @SerializedName("cancel") CANCEL;

    static DuplicateRunPolicy parse(Object value) {
        if ("reject".equals(value)) return REJECT;
        if ("cancel".equals(value)) return CANCEL;
        throw new IllegalArgumentException("duplicateRunPolicy must be 'reject' or 'cancel'");
    }
}
