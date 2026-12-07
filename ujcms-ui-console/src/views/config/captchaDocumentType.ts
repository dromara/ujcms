// 第三方验证服务的脚本来源写在控制台页面的 CSP 里（随 /cp/ 页面下发），页面加载后不再变化。
// 记下本页面加载后第一次读到的验证码类型；保存成其它类型后，预览要刷新页面才能加载新服务的脚本
let documentType: string | undefined;

export const rememberDocumentCaptchaType = (type?: string): void => {
  if (documentType === undefined) documentType = type;
};

export const captchaTypeNeedsReload = (type?: string): boolean => documentType !== undefined && type !== documentType;
