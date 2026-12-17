package com.airag.domain.identity;

import com.airag.application.qa.QuestionContext;
import com.airag.application.qa.ReplyQueryResult;
import com.airag.application.qa.config.QaQueueProperties;
import com.airag.application.qa.service.QaQueueService;
import com.airag.domain.identity.model.UnifiedIdentity;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 双主体身份与用户级隔离测试。
 *
 * <p>覆盖三类场景：
 * <ol>
 *   <li>isolationKey 语义：subject + actor 组合，存量 human/direct 保持仅 subject；</li>
 *   <li>UnifiedIdentity 的 actor 归一化与显式 actor 判定；</li>
 *   <li>QaQueueService.getReply 的用户级归属校验（同平台不同用户/不同 Agent 不串）。</li>
 * </ol>
 */
class DualPrincipalIsolationTest {

    @TempDir
    Path tempDir;

    private QaQueueService queueService;

    @BeforeEach
    void setUp() {
        QaQueueProperties props = new QaQueueProperties();
        props.setQueueBasePath(tempDir.toString());
        queueService = new QaQueueService(props);
    }

    // ========== isolationKey 语义 ==========

    @Test
    void 存量真人问题隔离键仅含subject() {
        QuestionContext.AuthInfo auth = new QuestionContext.AuthInfo();
        auth.setSystemId("aiops");
        auth.setExternalUserId("zhangsan");
        assertEquals("zhangsan", auth.isolationKey());
    }

    @Test
    void 同一用户不同数字员工隔离键不同() {
        QuestionContext.AuthInfo agentA = new QuestionContext.AuthInfo();
        agentA.setExternalUserId("zhangsan");
        agentA.setActorType("agent");
        agentA.setActorId("agent-cs-01");

        QuestionContext.AuthInfo agentB = new QuestionContext.AuthInfo();
        agentB.setExternalUserId("zhangsan");
        agentB.setActorType("agent");
        agentB.setActorId("agent-billing-02");

        assertEquals("zhangsan|agent:agent-cs-01", agentA.isolationKey());
        assertEquals("zhangsan|agent:agent-billing-02", agentB.isolationKey());
        assertNotEquals(agentA.isolationKey(), agentB.isolationKey(),
                "同一用户由不同 Agent 发起的问答必须隔离（各自独立记忆）");
    }

    @Test
    void 不同用户的同一agent隔离键不同() {
        QuestionContext.AuthInfo u1 = new QuestionContext.AuthInfo();
        u1.setExternalUserId("zhangsan");
        u1.setActorType("agent");
        u1.setActorId("agent-cs-01");

        QuestionContext.AuthInfo u2 = new QuestionContext.AuthInfo();
        u2.setExternalUserId("lisi");
        u2.setActorType("agent");
        u2.setActorId("agent-cs-01");

        assertNotEquals(u1.isolationKey(), u2.isolationKey(),
                "同一 Agent 服务不同用户时必须按用户隔离");
    }

    @Test
    void 无subject的匿名问题隔离键为空() {
        QuestionContext.AuthInfo auth = new QuestionContext.AuthInfo();
        auth.setSystemId("aiops");
        assertEquals("", auth.isolationKey(), "无 subject 的匿名问题隔离键为空，跳过用户级校验");
    }

    // ========== UnifiedIdentity actor 归一化 ==========

    @Test
    void 存量身份缺省为humanDirect且无显式actor() {
        UnifiedIdentity identity = new UnifiedIdentity();
        identity.setExternalUserId("zhangsan");
        assertEquals("human", identity.effectiveActorType());
        assertEquals("direct", identity.effectiveDelegationMode());
        assertFalse(identity.hasExplicitActor());
        assertFalse(identity.isAgentActor());
    }

    @Test
    void 数字员工身份正确识别() {
        UnifiedIdentity identity = new UnifiedIdentity();
        identity.setExternalUserId("zhangsan");
        identity.setActorType("agent");
        identity.setActorId("agent-cs-01");
        identity.setDelegationMode("delegated");
        assertTrue(identity.isAgentActor());
        assertTrue(identity.hasExplicitActor());
        assertTrue(identity.getCallerIdentifier().contains("actor[agent:agent-cs-01]"));
    }

    // ========== QaQueueService 用户级隔离 ==========

    private QuestionContext.AuthInfo auth(String subject, String actorType, String actorId) {
        QuestionContext.AuthInfo a = new QuestionContext.AuthInfo();
        a.setSystemId("aiops");
        a.setExternalUserId(subject);
        if (actorType != null) a.setActorType(actorType);
        if (actorId != null) a.setActorId(actorId);
        return a;
    }

    private String submitWithAuth(String subject, String actorType, String actorId) {
        QuestionContext ctx = new QuestionContext();
        ctx.setCallerSystem("aiops");
        ctx.setQuestion("测试问题 " + subject);
        ctx.setQuestionType("other");
        ctx.setAuthInfo(auth(subject, actorType, actorId));
        return queueService.submit(ctx).getQuestionId();
    }

    @Test
    void 同平台不同用户无法读取对方回复() {
        String qid = submitWithAuth("zhangsan", null, null);
        String zhangsanKey = auth("zhangsan", null, null).isolationKey();
        String lisiKey = auth("lisi", null, null).isolationKey();

        assertEquals("pending", queueService.getReply(qid, "aiops", zhangsanKey).getStatus());
        assertEquals("not_found", queueService.getReply(qid, "aiops", lisiKey).getStatus(),
                "不同用户不应读取到对方的问题，且不泄漏存在性");
    }

    @Test
    void 同用户不同数字员工无法互相读取() {
        String qid = submitWithAuth("zhangsan", "agent", "agent-cs-01");
        String keyA = auth("zhangsan", "agent", "agent-cs-01").isolationKey();
        String keyB = auth("zhangsan", "agent", "agent-billing-02").isolationKey();

        assertEquals("pending", queueService.getReply(qid, "aiops", keyA).getStatus());
        assertEquals("not_found", queueService.getReply(qid, "aiops", keyB).getStatus(),
                "同一用户的不同 Agent 不应串接上下文");
    }

    @Test
    void 存量调用与存量问题跳过用户级校验() {
        String qid = submitWithAuth("zhangsan", null, null);
        // 请求方未传 isolationKey（存量调用）→ 放行
        ReplyQueryResult legacyCaller = queueService.getReply(qid, "aiops");
        assertEquals("pending", legacyCaller.getStatus());

        // 存量问题（无 AuthInfo）→ 放行
        QuestionContext legacyCtx = new QuestionContext();
        legacyCtx.setCallerSystem("aiops");
        legacyCtx.setQuestion("老问题");
        legacyCtx.setQuestionType("other");
        String legacyQid = queueService.submit(legacyCtx).getQuestionId();
        assertEquals("pending",
                queueService.getReply(legacyQid, "aiops", auth("anyone", null, null).isolationKey()).getStatus());
    }

    @Test
    void 跨系统校验仍生效() {
        String qid = submitWithAuth("zhangsan", null, null);
        assertThrows(Exception.class, () -> queueService.getReply(qid, "other-system", "zhangsan"),
                "questionId 中的 callerSystem 必须与请求方一致");
    }
}
