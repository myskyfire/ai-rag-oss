package com.airag.domain.search.port;

import com.airag.domain.search.service.KnowledgeMaintenanceSignal;
import java.util.List;

/**
 * 知识维护信号出口（扩展点）：由应用层实现，负责幂等去重与异步通知负责人。
 *
 * <p>检索域只依赖此端口，不感知站内信/工单的具体实现；未注册实现时信号被忽略，
 * 检索行为不变。</p>
 */
public interface KnowledgeMaintenanceSink {

    /** 接收本轮检索产生的维护信号，实现必须 fail-soft 且不得阻塞检索返回。 */
    void accept(List<KnowledgeMaintenanceSignal> signals);
}
