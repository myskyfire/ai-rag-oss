package com.airag.application.structuredsource.spi;

import com.airag.application.structuredsource.model.StructuredSourceProjection;
import com.airag.application.structuredsource.model.StructuredSourcePublishContext;
import com.airag.application.structuredsource.model.StructuredSourceTemplateKey;
import java.util.Map;

/**
 * 结构化来源模板的精确版本化扩展契约。
 *
 * <p>实现类只负责其领域输入的确定性校验、规范化与通用投影：不得执行授权、拼接来源范围、
 * 持久化正文、创建任务、写入 Neo4j 或调用任何远程服务。{@link #key()} 必须返回精确的
 * 模板 ID、版本和输入格式，不能依赖模糊匹配。</p>
 */
public interface StructuredSourceTemplate {

    StructuredSourceTemplateKey key();

    String sourceNamespace();

    /**
     * 校验来源内容并生成无副作用的通用投影。
     *
     * @param context 服务端创建的发布上下文和来源范围
     * @param content 已受控反序列化的上游业务内容
     * @return 可供发布核心创建正文与声明关系的确定性投影
     */
    StructuredSourceProjection project(StructuredSourcePublishContext context, Map<String, Object> content);
}
