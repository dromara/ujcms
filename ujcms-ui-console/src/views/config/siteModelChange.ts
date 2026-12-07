import i18n from '@/i18n';

/**
 * 改选站点的“自定义设置模型”前确认：保存时只保留新模型里有的字段，其余自定义设置值被删除，切回原模型也找不回来。
 * 站点设置（基础设置页签）与站点管理的编辑表单共用。确定返回 true
 */
export const confirmSiteModelChange = async (): Promise<boolean> => {
  const { t } = i18n.global;
  try {
    await ElMessageBox.confirm(t('site.model.changeConfirm'), t('site.model'), {
      type: 'warning',
      closeOnHashChange: false,
    });
    return true;
  } catch {
    return false;
  }
};
