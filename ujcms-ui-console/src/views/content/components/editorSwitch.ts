// 正文编辑器类型的切换（文章、栏目、专题的编辑页共用）

// 仅由空白构成（空段落 / 换行 / 空格 / &nbsp;）的正文视为无内容，避免对空正文弹出多余确认。
// 含图片、音视频、表格等非文本元素时不算空白，仍需提醒。
export const isBlankHtml = (html?: string): boolean => !html || /^(\s|&nbsp;|<p>|<\/p>|<br\s*\/?>)*$/i.test(html);

/**
 * 能否切换编辑器类型。富文本(1) → Markdown(2) 经 Turndown 有损转换，颜色/字号/对齐/自定义样式及嵌入音视频等
 * 富文本专有格式会丢失，且 MarkdownEditor 挂载时会立即用转换结果覆盖原始 HTML，故正文非空时先确认；
 * Markdown(2) → 富文本(1) 保留已渲染 HTML、仅丢弃 markdown 源，无需确认。
 * 调用方用 :model-value + @change（而非 v-model）：确认前不改 editorType，避免 MarkdownEditor 在确认前挂载并转换。
 */
export const confirmEditorSwitch = async (prev: number | undefined, next: number, html: string | undefined, t: (key: string) => string): Promise<boolean> => {
  if (next === prev) {
    return false;
  }
  if (prev === 1 && next === 2 && !isBlankHtml(html)) {
    try {
      await ElMessageBox.confirm(t('article.editorType.switch.confirm.message'), t('article.editorType.switch.confirm.title'), {
        type: 'warning',
        confirmButtonText: t('ok'),
        cancelButtonText: t('cancel'),
      });
    } catch {
      return false;
    }
  }
  return true;
};
