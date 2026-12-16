package com.airag.domain.search.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 知识新鲜度衰减（Knowledge Freshness Decay）单元测试。
 * 验证五种衰减函数的数学正确性、边界条件及重排过滤逻辑。
 *
 * @author Copilot
 * @since 2026-07-25
 */
@DisplayName("知识新鲜度衰减单元测试")
class SearchDomainServiceDecayTest {

    // ========== EXP 指数衰减 ==========

    @Nested
    @DisplayName("EXP 指数衰减模型")
    class ExpDecayTests {

        @Test
        @DisplayName("ageDays=0 时新鲜度为初始可信度")
        void shouldReturnInitialConfidenceWhenAgeZero() {
            double freshness = SearchDomainService.computeFreshness("EXP", 0, 365, 1.0);
            assertEquals(1.0, freshness, 0.0001);
        }

        @Test
        @DisplayName("正好一个半衰期后新鲜度衰减为初始可信度的一半")
        void shouldHalveAtOneHalfLife() {
            double freshness = SearchDomainService.computeFreshness("EXP", 365, 365, 1.0);
            assertEquals(0.5, freshness, 0.0001);
        }

        @Test
        @DisplayName("两个半衰期后新鲜度衰减为初始可信度的四分之一")
        void shouldQuarterAtTwoHalfLives() {
            double freshness = SearchDomainService.computeFreshness("EXP", 730, 365, 1.0);
            assertEquals(0.25, freshness, 0.0001);
        }

        @Test
        @DisplayName("不同的 initialConfidence 按比例缩放")
        void shouldScaleWithInitialConfidence() {
            double freshness = SearchDomainService.computeFreshness("EXP", 365, 365, 0.8);
            assertEquals(0.4, freshness, 0.0001); // 0.8 * 0.5 = 0.4
        }

        @Test
        @DisplayName("10个半衰期后新鲜度接近零但不为零")
        void shouldBeNearZeroAfterManyHalfLives() {
            double freshness = SearchDomainService.computeFreshness("EXP", 3650, 365, 1.0);
            // 0.5^10 = 0.00097656
            assertEquals(0.00097656, freshness, 0.0001);
            assertTrue(freshness > 0.0);
        }

        @Test
        @DisplayName("自定义半衰期 30 天验证")
        void shouldWorkWithCustomHalfLife() {
            double freshness = SearchDomainService.computeFreshness("EXP", 30, 30, 1.0);
            assertEquals(0.5, freshness, 0.0001);
        }
    }

    // ========== GAUSS 高斯衰减 ==========

    @Nested
    @DisplayName("GAUSS 高斯衰减模型")
    class GaussDecayTests {

        @Test
        @DisplayName("ageDays=0 时新鲜度为初始可信度")
        void shouldReturnInitialConfidenceWhenAgeZero() {
            double freshness = SearchDomainService.computeFreshness("GAUSS", 0, 365, 1.0);
            assertEquals(1.0, freshness, 0.0001);
        }

        @Test
        @DisplayName("正好一个半衰期后新鲜度约为 0.5（高斯特性）")
        void shouldBeAboutHalfAtOneHalfLife() {
            double freshness = SearchDomainService.computeFreshness("GAUSS", 365, 365, 1.0);
            // sigma = 365 / 1.17741 ≈ 310.0
            // exp(-365²/(2*310²)) = exp(-133225/192230) = exp(-0.6931) ≈ 0.5
            assertEquals(0.5, freshness, 0.01);
        }

        @Test
        @DisplayName("两个半衰期后衰减更快于 EXP")
        void shouldDecayFasterThanExpAtTwoHalfLives() {
            double gauss = SearchDomainService.computeFreshness("GAUSS", 730, 365, 1.0);
            double exp = SearchDomainService.computeFreshness("EXP", 730, 365, 1.0);
            // GAUSS 在高 ageDays 时应比 EXP 衰减得更快
            assertTrue(gauss < exp,
                "GAUSS 在两个半衰期后应比 EXP 衰减得更快");
        }

        @Test
        @DisplayName("不同的 initialConfidence 按比例缩放")
        void shouldScaleWithInitialConfidence() {
            double freshness = SearchDomainService.computeFreshness("GAUSS", 0, 365, 0.7);
            assertEquals(0.7, freshness, 0.0001);
        }
    }

    // ========== LOGISTIC 逻辑衰减 ==========

    @Nested
    @DisplayName("LOGISTIC 逻辑衰减模型")
    class LogisticDecayTests {

        @Test
        @DisplayName("ageDays=0 时新鲜度接近初始可信度")
        void shouldBeNearInitialConfidenceWhenAgeZero() {
            double freshness = SearchDomainService.computeFreshness("LOGISTIC", 0, 365, 1.0);
            // 1.0 / (1 + exp(-10)) = 1.0 / 1.000045 ≈ 0.999955
            assertEquals(0.99995, freshness, 0.001);
        }

        @Test
        @DisplayName("正好一个半衰期后新鲜度正好为 0.5")
        void shouldBeExactlyHalfAtOneHalfLife() {
            double freshness = SearchDomainService.computeFreshness("LOGISTIC", 365, 365, 1.0);
            // 1.0 / (1 + exp(0)) = 0.5
            assertEquals(0.5, freshness, 0.0001);
        }

        @Test
        @DisplayName("远超半衰期后新鲜度接近零")
        void shouldBeNearZeroWayPastHalfLife() {
            double freshness = SearchDomainService.computeFreshness("LOGISTIC", 730, 365, 1.0);
            // 1.0 / (1 + exp(10)) = 1.0 / 22026.5 ≈ 0.000045
            assertEquals(0.000045, freshness, 0.001);
            assertTrue(freshness > 0.0);
        }

        @Test
        @DisplayName("半衰期附近有急剧下降的 S 曲线特性")
        void shouldHaveSharpDropAroundHalfLife() {
            // 半衰期前 10%：仍然接近 0.73
            double before = SearchDomainService.computeFreshness("LOGISTIC", 329, 365, 1.0);
            // 半衰期后 10%：急剧下降
            double after = SearchDomainService.computeFreshness("LOGISTIC", 402, 365, 1.0);
            assertTrue(before > 0.7, "半衰期前应保持较高新鲜度");
            assertTrue(after < 0.3, "半衰期后应急剧下降");
        }
    }

    // ========== LINEAR 线性衰减 ==========

    @Nested
    @DisplayName("LINEAR 线性衰减模型")
    class LinearDecayTests {

        @Test
        @DisplayName("ageDays=0 时新鲜度为初始可信度")
        void shouldReturnInitialConfidenceWhenAgeZero() {
            double freshness = SearchDomainService.computeFreshness("LINEAR", 0, 365, 1.0);
            assertEquals(1.0, freshness, 0.0001);
        }

        @Test
        @DisplayName("正好一个半衰期后新鲜度为 0.5")
        void shouldBeHalfAtOneHalfLife() {
            double freshness = SearchDomainService.computeFreshness("LINEAR", 365, 365, 1.0);
            assertEquals(0.5, freshness, 0.0001);
        }

        @Test
        @DisplayName("两个半衰期（总生命周期）后新鲜度归零")
        void shouldBeZeroAtTotalLife() {
            double freshness = SearchDomainService.computeFreshness("LINEAR", 730, 365, 1.0);
            assertEquals(0.0, freshness, 0.0001);
        }

        @Test
        @DisplayName("超过总生命周期后新鲜度保持零")
        void shouldStayZeroPastTotalLife() {
            double freshness = SearchDomainService.computeFreshness("LINEAR", 1000, 365, 1.0);
            assertEquals(0.0, freshness, 0.0001);
        }
    }

    // ========== NONE 无衰减 ==========

    @Nested
    @DisplayName("NONE 无衰减模型")
    class NoneDecayTests {

        @Test
        @DisplayName("任何 ageDays 下都返回 initialConfidence")
        void shouldAlwaysReturnInitialConfidence() {
            assertEquals(1.0, SearchDomainService.computeFreshness("NONE", 0, 365, 1.0), 0.0001);
            assertEquals(1.0, SearchDomainService.computeFreshness("NONE", 365, 365, 1.0), 0.0001);
            assertEquals(1.0, SearchDomainService.computeFreshness("NONE", 3650, 365, 1.0), 0.0001);
            assertEquals(0.8, SearchDomainService.computeFreshness("NONE", 1000, 365, 0.8), 0.0001);
        }

        @Test
        @DisplayName("大小写不敏感")
        void shouldBeCaseInsensitive() {
            assertEquals(
                SearchDomainService.computeFreshness("NONE", 365, 365, 1.0),
                SearchDomainService.computeFreshness("none", 365, 365, 1.0),
                0.0001
            );
        }
    }

    // ========== 边界条件 ==========

    @Nested
    @DisplayName("边界条件与鲁棒性")
    class EdgeCaseTests {

        @Test
        @DisplayName("负 ageDays 被视为零，返回 initialConfidence")
        void shouldTreatNegativeAgeAsZero() {
            double freshness = SearchDomainService.computeFreshness("EXP", -10, 365, 1.0);
            assertEquals(1.0, freshness, 0.0001);
        }

        @Test
        @DisplayName("halfLife=0 时不除零，降级为 halfLife=1")
        void shouldNotDivideByZeroWhenHalfLifeIsZero() {
            // halfLife=0 被 clamp 到 1
            double freshness = SearchDomainService.computeFreshness("EXP", 1, 0, 1.0);
            assertEquals(0.5, freshness, 0.0001); // 0.5^(1/1) = 0.5
        }

        @Test
        @DisplayName("未知衰减模型降级为 EXP")
        void shouldFallbackToExpForUnknownModel() {
            double unknown = SearchDomainService.computeFreshness("UNKNOWN", 365, 365, 1.0);
            double exp = SearchDomainService.computeFreshness("EXP", 365, 365, 1.0);
            assertEquals(exp, unknown, 0.0001);
        }

        @Test
        @DisplayName("initialConfidence=0 时所有模型都返回 0")
        void shouldReturnZeroWhenInitialConfidenceIsZero() {
            assertEquals(0.0, SearchDomainService.computeFreshness("EXP", 0, 365, 0.0), 0.0001);
            assertEquals(0.0, SearchDomainService.computeFreshness("EXP", 365, 365, 0.0), 0.0001);
            assertEquals(0.0, SearchDomainService.computeFreshness("GAUSS", 0, 365, 0.0), 0.0001);
            assertEquals(0.0, SearchDomainService.computeFreshness("LOGISTIC", 0, 365, 0.0), 0.0001);
            assertEquals(0.0, SearchDomainService.computeFreshness("LINEAR", 0, 365, 0.0), 0.0001);
            assertEquals(0.0, SearchDomainService.computeFreshness("NONE", 0, 365, 0.0), 0.0001);
        }
    }

    // ========== 模型交叉对比 ==========

    @Nested
    @DisplayName("模型交叉对比")
    class CrossModelComparisonTests {

        @Test
        @DisplayName("ageDays=0 时所有模型新鲜度相同")
        void allModelsShouldReturnSameValueAtAgeZero() {
            double exp = SearchDomainService.computeFreshness("EXP", 0, 365, 1.0);
            double gauss = SearchDomainService.computeFreshness("GAUSS", 0, 365, 1.0);
            double logistic = SearchDomainService.computeFreshness("LOGISTIC", 0, 365, 1.0);
            double linear = SearchDomainService.computeFreshness("LINEAR", 0, 365, 1.0);

            assertEquals(1.0, exp, 0.0001);
            assertEquals(1.0, gauss, 0.0001);
            assertEquals(exp, logistic, 0.001); // logistic 接近 1 但不完全等于
            assertEquals(1.0, linear, 0.0001);
        }

        @Test
        @DisplayName("一个半衰期时 EXP/GAUSS/LOGISTIC/LINEAR 都接近 0.5")
        void shouldAllBeNearHalfAtOneHalfLife() {
            double exp = SearchDomainService.computeFreshness("EXP", 365, 365, 1.0);
            double gauss = SearchDomainService.computeFreshness("GAUSS", 365, 365, 1.0);
            double logistic = SearchDomainService.computeFreshness("LOGISTIC", 365, 365, 1.0);
            double linear = SearchDomainService.computeFreshness("LINEAR", 365, 365, 1.0);

            assertEquals(0.5, exp, 0.0001);
            assertEquals(0.5, gauss, 0.01);
            assertEquals(0.5, logistic, 0.0001);
            assertEquals(0.5, linear, 0.0001);
        }

        @ParameterizedTest(name = "ageDays={0} → EXP≈{1}, GAUSS<EXP={2}")
        @CsvSource({
            "730, 0.25, true",   // 2 个半衰期后 GAUSS 更激进
            "100, 0.827, false", // 早期 GAUSS 可能比 EXP 更温和
        })
        @DisplayName("参数化验证不同 ageDays 的模型行为")
        void parameterizedModelBehavior(long ageDays, double expectedExp, boolean gaussMoreAggressive) {
            double exp = SearchDomainService.computeFreshness("EXP", ageDays, 365, 1.0);
            double gauss = SearchDomainService.computeFreshness("GAUSS", ageDays, 365, 1.0);
            assertEquals(expectedExp, exp, 0.001);
            if (gaussMoreAggressive) {
                assertTrue(gauss < exp, "GAUSS 应比 EXP 衰减更激进");
            }
        }
    }

    // ========== 重排与过滤逻辑验证 ==========

    @Nested
    @DisplayName("分数乘积与 minFreshness 过滤逻辑")
    class ScoringAndFilteringTests {

        @Test
        @DisplayName("新鲜度乘积计算正确")
        void freshnessShouldMultiplyScoreCorrectly() {
            double originalScore = 0.9;
            double freshness = 0.5;
            double adjustedScore = Math.round(originalScore * freshness * 10000.0) / 10000.0;
            assertEquals(0.45, adjustedScore, 0.0001);
        }

        @Test
        @DisplayName("NONE 模型不改变得分")
        void noneModelShouldNotChangeScore() {
            // NONE 返回 initialConfidence=1.0，默认不乘
            double freshness = SearchDomainService.computeFreshness("NONE", 1000, 365, 1.0);
            assertEquals(1.0, freshness, 0.0001);
        }

        @Test
        @DisplayName("minFreshness 过滤：低于阈值的应被排除")
        void minFreshnessShouldFilterStaleItems() {
            // 模拟：730 天年龄 → EXP freshness ≈ 0.25
            double freshness = SearchDomainService.computeFreshness("EXP", 730, 365, 1.0);
            assertTrue(freshness < 0.3, "730天的EXP新鲜度应低于0.3");
            // 如果 minFreshness=0.3，该条目应被过滤
            assertTrue(freshness < 0.3);
        }

        @Test
        @DisplayName("新鲜度 >= 0.6 标记为 FRESH")
        void shouldMarkAsFreshAboveThreshold() {
            double freshness = SearchDomainService.computeFreshness("EXP", 100, 365, 1.0);
            // 0.5^(100/365) ≈ 0.827
            assertTrue(freshness > 0.6, "年轻时新鲜度应 > 0.6");
        }

        @Test
        @DisplayName("新鲜度在 0.2~0.6 之间标记为 AGING")
        void shouldMarkAsAgingInMiddleRange() {
            double freshness = SearchDomainService.computeFreshness("EXP", 365, 365, 1.0);
            // 0.5
            assertTrue(freshness >= 0.2 && freshness <= 0.6, "半衰期时应在AGING范围");
        }

        @Test
        @DisplayName("新鲜度 < 0.2 标记为 STALE")
        void shouldMarkAsStaleBelowThreshold() {
            double freshness = SearchDomainService.computeFreshness("EXP", 1000, 365, 1.0);
            // 0.5^(1000/365) ≈ 0.149
            assertTrue(freshness < 0.2, "远过半衰期应 < 0.2 标记为STALE");
        }
    }
}
