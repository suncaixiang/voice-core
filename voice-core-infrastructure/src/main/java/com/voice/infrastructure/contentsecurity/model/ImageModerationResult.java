package com.voice.infrastructure.contentsecurity.model;

import com.voice.infrastructure.contentsecurity.enums.ModerationStatus;

import java.util.List;

/**
 * 一次同步图片审核的结果。
 *
 * @author scx
 */
public final class ImageModerationResult {
    private final ModerationStatus status;
    private final String riskLevel;
    private final List<String> labels;
    private final String requestId;
    private final long elapsedMillis;
    private final String message;

    private ImageModerationResult(ModerationStatus status, String riskLevel, List<String> labels, String requestId,
                                  long elapsedMillis, String message) {
        this.status = status;
        this.riskLevel = riskLevel == null ? "" : riskLevel;
        this.labels = labels == null ? List.of() : List.copyOf(labels);
        this.requestId = requestId == null ? "" : requestId;
        this.elapsedMillis = elapsedMillis;
        this.message = message == null ? "" : message;
    }

    /**
     * 组装一次审核结果。
     */
    public static ImageModerationResult of(ModerationStatus status, String riskLevel, List<String> labels,
                                           String requestId, long elapsedMillis, String message) {
        return new ImageModerationResult(status, riskLevel, labels, requestId, elapsedMillis, message);
    }

    /**
     * 只有 PASS 可以发布。失败、超时和未配置都不是通过。
     */
    public boolean passed() {
        return status == ModerationStatus.PASS;
    }

    public ModerationStatus getStatus() {
        return status;
    }

    public String getRiskLevel() {
        return riskLevel;
    }

    public List<String> getLabels() {
        return labels;
    }

    public String getRequestId() {
        return requestId;
    }

    public long getElapsedMillis() {
        return elapsedMillis;
    }

    public String getMessage() {
        return message;
    }
}
