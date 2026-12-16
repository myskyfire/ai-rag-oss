package com.airag.controller;

import com.airag.application.social.FavoriteUseCase;
import com.airag.application.social.ShareUseCase;
import com.airag.common.response.ApiResponse;
import com.airag.common.response.PageVO;
import com.airag.common.trace.TraceIdHolder;
import com.airag.infrastructure.entity.FavoriteEntity;
import com.airag.infrastructure.entity.KnowledgeItemEntity;
import com.airag.infrastructure.entity.ShareEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 用户收藏与文档分享外链接口（P2-14 骨架）。
 */
@RestController
@RequestMapping("/rag/social")
public class SocialController {

    private final FavoriteUseCase favoriteUseCase;
    private final ShareUseCase shareUseCase;

    public SocialController(FavoriteUseCase favoriteUseCase, ShareUseCase shareUseCase) {
        this.favoriteUseCase = favoriteUseCase;
        this.shareUseCase = shareUseCase;
    }

    // ── 收藏 ──
    @PostMapping("/favorite/{itemId}/toggle")
    public ApiResponse<Map<String, Object>> toggleFavorite(@PathVariable Long itemId) {
        boolean favorited = favoriteUseCase.toggle(itemId);
        return ApiResponse.success(Map.of("favorited", favorited), TraceIdHolder.getOrCreate());
    }

    @GetMapping("/favorite/{itemId}")
    public ApiResponse<Map<String, Object>> isFavorited(@PathVariable Long itemId) {
        return ApiResponse.success(Map.of("favorited", favoriteUseCase.isFavorited(itemId)),
                TraceIdHolder.getOrCreate());
    }

    @GetMapping("/favorites")
    public ApiResponse<PageVO<FavoriteEntity>> favorites(
            @RequestParam(required = false) Long kbId,
            @RequestParam(required = false, defaultValue = "1") Integer pageNo,
            @RequestParam(required = false, defaultValue = "20") Integer pageSize) {
        return ApiResponse.success(favoriteUseCase.list(kbId, pageNo, pageSize), TraceIdHolder.getOrCreate());
    }

    // ── 分享外链 ──
    @PostMapping("/share/{itemId}")
    public ApiResponse<ShareEntity> createShare(@PathVariable Long itemId,
                                                @RequestBody(required = false) ShareRequest request) {
        Long ttl = request == null ? null : request.getTtlHours();
        return ApiResponse.success(shareUseCase.create(itemId, ttl), TraceIdHolder.getOrCreate());
    }

    /** 通过 token 访问分享（骨架：仍需登录态）。 */
    @GetMapping("/share/resolve")
    public ApiResponse<KnowledgeItemEntity> resolveShare(@RequestParam String token) {
        return ApiResponse.success(shareUseCase.resolve(token), TraceIdHolder.getOrCreate());
    }

    @PostMapping("/share/{shareId}/revoke")
    public ApiResponse<Void> revokeShare(@PathVariable Long shareId) {
        shareUseCase.revoke(shareId);
        return ApiResponse.success(null, TraceIdHolder.getOrCreate());
    }

    @GetMapping("/share/item/{itemId}")
    public ApiResponse<List<ShareEntity>> listShares(@PathVariable Long itemId) {
        return ApiResponse.success(shareUseCase.listByItem(itemId), TraceIdHolder.getOrCreate());
    }

    public static class ShareRequest {
        private Long ttlHours;
        public Long getTtlHours() { return ttlHours; }
        public void setTtlHours(Long ttlHours) { this.ttlHours = ttlHours; }
    }
}
