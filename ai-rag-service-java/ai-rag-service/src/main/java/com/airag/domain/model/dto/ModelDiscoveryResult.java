package com.airag.domain.model.dto;

import java.util.ArrayList;
import java.util.List;

/**
 * 模型列表拉取结果。
 *
 * @author Copilot
 * @since 2026-12-12
 */
public class ModelDiscoveryResult {

    private boolean success;
    private String message;
    private List<ModelDiscoveryItem> models = new ArrayList<>();

    public static ModelDiscoveryResult ok(List<ModelDiscoveryItem> models) {
        ModelDiscoveryResult r = new ModelDiscoveryResult();
        r.success = true;
        r.message = "success";
        r.models = models != null ? models : new ArrayList<>();
        return r;
    }

    public static ModelDiscoveryResult fail(String message) {
        ModelDiscoveryResult r = new ModelDiscoveryResult();
        r.success = false;
        r.message = message;
        return r;
    }

    public boolean isSuccess() { return success; }
    public void setSuccess(boolean success) { this.success = success; }

    public String getMessage() { return message; }
    public void setMessage(String message) { this.message = message; }

    public List<ModelDiscoveryItem> getModels() { return models; }
    public void setModels(List<ModelDiscoveryItem> models) { this.models = models; }
}
