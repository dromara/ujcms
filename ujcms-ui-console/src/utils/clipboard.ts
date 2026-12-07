import i18n from '@/i18n';

/**
 * 复制文字到剪贴板，成功返回 true。navigator.clipboard 只在安全上下文（HTTPS，或 localhost）里有：内网用 http 打开控制台时
 * 它不存在，退回隐藏文本框 + execCommand('copy')
 */
export const copyText = async (text: string): Promise<boolean> => {
  if (window.isSecureContext && navigator.clipboard != null) {
    try {
      await navigator.clipboard.writeText(text);
      return true;
    } catch {
      // 浏览器拒绝（如页面没有焦点）：再试一次旧办法
    }
  }
  const textarea = document.createElement('textarea');
  textarea.value = text;
  textarea.setAttribute('readonly', '');
  textarea.style.position = 'fixed';
  textarea.style.top = '-1000px';
  textarea.style.opacity = '0';
  document.body.appendChild(textarea);
  textarea.select();
  try {
    return document.execCommand('copy');
  } catch {
    return false;
  } finally {
    document.body.removeChild(textarea);
  }
};

/**
 * 复制并提示结果：成功提示“操作成功”；失败时说明原因（多半是用 http 打开了控制台），请手动选中复制
 */
export const copyWithMessage = async (text?: string | null): Promise<void> => {
  if (!text) return;
  const { t } = i18n.global;
  if (await copyText(text)) {
    ElMessage.success(t('success'));
  } else {
    ElMessage.error(t('error.copyFailed'));
  }
};
