/**
 * 模型配置就绪检查 Composable
 *
 * 文档导入前必须至少配置一个 Embedding 模型和一个 LLM 模型（均已启用且已配置 API Key）。
 * 模型配置的唯一来源是后端 kb_model（页面「系统设置 → 模型配置」），本 composable
 * 只做前端拦截，不再读取任何本地/环境配置文件。
 */
import { computed, ref } from "vue";
import { getModelList } from "@/api";

/** 导入文档所必需的模型类型 */
export const REQUIRED_IMPORT_MODELS = [
  { type: "embedding", label: "Embedding（向量化）" },
  { type: "llm", label: "LLM（大语言模型）" },
];

/**
 * 检查当前系统的模型配置是否满足文档导入要求。
 *
 * 判定规则：后端 /rag/models（不带 modelType）返回的是“已启用”模型列表；
 * 对每种必需类型，至少存在一条 isEnabled !== false 且 apiKeyConfigured === true 的记录。
 */
export function useModelReadiness() {
  const loading = ref(false);
  const checked = ref(false);
  const checkError = ref("");
  const models = ref([]);

  /** 已启用且已配置密钥的模型类型集合（小写） */
  const configuredTypes = computed(() => {
    const types = new Set();
    for (const model of models.value || []) {
      if (!model) continue;
      const enabled = model.isEnabled === true || model.isEnabled === 1;
      if (!enabled || model.apiKeyConfigured !== true) continue;
      if (model.modelType) types.add(String(model.modelType).toLowerCase());
    }
    return types;
  });

  /** 缺少的模型类型 [{ type, label }] */
  const missingModels = computed(() =>
    REQUIRED_IMPORT_MODELS.filter((item) => !configuredTypes.value.has(item.type))
  );

  /** 缺少的模型名称，用于提示文案 */
  const missingLabels = computed(() =>
    missingModels.value.map((item) => item.label).join("、")
  );

  /** 是否允许导入：检查完成且无缺失项（检查失败时按未就绪处理，fail-closed） */
  const ready = computed(() => checked.value && missingModels.value.length === 0);

  /** 缺失类型的 key 列表，如 ["embedding", "llm"]，供配置页高亮定位 */
  const missingTypeKeys = computed(() => missingModels.value.map((item) => item.type));

  /**
   * 跳转到模型配置页，并通过 query.missing 传递缺失类型，供配置页高亮定位。
   * @param {object} router Vue Router 实例
   * @param {object} [extraQuery] 额外 query，如来源来源页信息
   */
  function redirectToModelConfig(router, extraQuery = {}) {
    if (!router) return;
    router.push({
      name: "modelConfig",
      query: {
        ...extraQuery,
        ...(missingTypeKeys.value.length
          ? { missing: missingTypeKeys.value.join(",") }
          : {}),
      },
    });
  }

  /**
   * 检查模型配置，若未就绪则直接跳转模型配置页。
   * @param {object} router Vue Router 实例
   * @param {object} [extraQuery] 额外 query
   * @returns {Promise<boolean>} 是否就绪（未就绪时已发起跳转）
   */
  async function checkAndRedirect(router, extraQuery = {}) {
    const ok = await checkModelReadiness();
    if (!ok) redirectToModelConfig(router, extraQuery);
    return ok;
  }

  /**
   * 重新读取模型配置。
   * @returns {Promise<boolean>} 是否就绪
   */
  async function checkModelReadiness() {
    loading.value = true;
    checkError.value = "";
    try {
      const res = await getModelList({});
      const data = res?.data?.data;
      const list = Array.isArray(data)
        ? data
        : Array.isArray(data?.records)
          ? data.records
          : [];
      models.value = list;
      checked.value = true;
    } catch (error) {
      checkError.value = error?.response?.data?.message || "模型配置读取失败";
      models.value = [];
      checked.value = true;
    } finally {
      loading.value = false;
    }
    return ready.value;
  }

  return {
    loading,
    checked,
    checkError,
    models,
    configuredTypes,
    missingModels,
    missingLabels,
    missingTypeKeys,
    ready,
    checkModelReadiness,
    redirectToModelConfig,
    checkAndRedirect,
  };
}
