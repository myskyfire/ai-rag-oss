package com.airag.application.retention;

import com.airag.domain.retention.RetentionProperties;
import com.airag.domain.retention.RetentionRunResult;
import com.airag.domain.retention.RetentionService;
import org.springframework.stereotype.Component;

/**
 * 保留期与归档用例（能力 3）。
 *
 * <p>把 Controller 与 Domain 隔开是本项目的既有约定。这里额外承担一件事：
 * 把「手动触发一轮」暴露成可解释的操作——灰度期间需要能立刻验证策略效果，
 * 而不是等到第二天凌晨 03:30。</p>
 */
@Component
public class RetentionUseCase {

    private final RetentionService retentionService;
    private final RetentionProperties retentionProperties;

    public RetentionUseCase(RetentionService retentionService,
                            RetentionProperties retentionProperties) {
        this.retentionService = retentionService;
        this.retentionProperties = retentionProperties;
    }

    /**
     * 查询当前保留期策略配置。
     */
    public RetentionProperties describePolicy() {
        return retentionProperties;
    }

    /**
     * 手动触发一轮保留期策略。
     *
     * <p><b>不受总开关限制吗</b>——受限。手动触发是「立即执行一次既定策略」，
     * 策略本身被关掉时执行它没有意义；但归档/清理的子开关仍各自生效，
     * 即总开关打开、清理开关关闭时手动触发也只做归档。</p>
     *
     * @return 本轮执行结果
     */
    public RetentionRunResult runOnce() {
        return retentionService.runOnce();
    }

    /**
     * 手动归档单条目。
     *
     * @param itemId 条目 ID
     * @return true=状态已变更
     */
    public boolean archiveItem(Long itemId) {
        return retentionService.archiveItem(itemId);
    }

    /**
     * 恢复归档单条目。
     *
     * @param itemId 条目 ID
     * @return true=状态已变更
     */
    public boolean restoreItem(Long itemId) {
        return retentionService.restoreItem(itemId);
    }
}
