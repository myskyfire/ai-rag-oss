import MarkdownIt from "markdown-it";
import DOMPurify from "dompurify";

/**
 * 统一的 Markdown 渲染器（供问答消息正文使用）。
 *
 * 设计要点：
 * - html:false —— 正文中的原生 HTML 一律当文本转义，不走 markdown-it 的 HTML 通道；
 * - DOMPurify 二次净化 —— v-html 直接注入 DOM，必须再做一次白名单清洗防 XSS；
 * - breaks:true —— 保留旧版「单换行即 <br>」的观感（LLM 常按视觉换行排版）；
 * - 外链统一 target=_blank + noopener。
 *
 * 支持：标题、表格、有序/无序列表、引用块、代码块、行内代码、粗体、斜体、链接、分隔线。
 */
const md = new MarkdownIt({
  html: false,
  linkify: true,
  breaks: true,
  typographer: false,
});

const defaultLinkOpen =
  md.renderer.rules.link_open ||
  function (tokens, idx, options, env, self) {
    return self.renderToken(tokens, idx, options, env, self);
  };

md.renderer.rules.link_open = function (tokens, idx, options, env, self) {
  tokens[idx].attrSet("target", "_blank");
  tokens[idx].attrSet("rel", "noopener noreferrer");
  return defaultLinkOpen(tokens, idx, options, env, self);
};

/**
 * 把 Markdown 文本渲染为经过净化的 HTML 字符串。
 * @param {string} text
 * @returns {string}
 */
export function renderMarkdown(text) {
  if (!text || typeof text !== "string") return "";
  const rawHtml = md.render(text);
  return DOMPurify.sanitize(rawHtml, {
    ADD_ATTR: ["target", "rel", "class"],
  });
}
