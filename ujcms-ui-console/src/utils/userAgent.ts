/**
 * 把 User-Agent 归纳成“浏览器 版本 · 系统”，给登录会话列表用：人要认的是“这是不是我的那台电脑、那个浏览器”，
 * 整串 User-Agent 认不出来。认不出的原样返回（接口客户端、脚本），空值返回空串。只是显示用的提示，不参与任何判断。
 */
const BROWSERS: [RegExp, string][] = [
  // 顺序有讲究：微信、Edge、Opera 的 User-Agent 里都带着 Chrome/ 和 Safari/，先认特殊的
  [/MicroMessenger\/([\d.]+)/, 'WeChat'],
  [/Edg(?:e|A|iOS)?\/([\d.]+)/, 'Edge'],
  [/OPR\/([\d.]+)/, 'Opera'],
  [/Firefox\/([\d.]+)/, 'Firefox'],
  [/(?:Chrome|CriOS)\/([\d.]+)/, 'Chrome'],
  [/Version\/([\d.]+).*Safari\//, 'Safari'],
];
const SYSTEMS: [RegExp, string][] = [
  [/HarmonyOS|OpenHarmony/, 'HarmonyOS'],
  [/Android/, 'Android'],
  [/iPhone|iPad|iPod/, 'iOS'],
  [/Windows NT/, 'Windows'],
  [/Mac OS X|Macintosh/, 'macOS'],
  [/Linux|X11/, 'Linux'],
];

export const summariseUserAgent = (userAgent?: string | null): string => {
  if (!userAgent) {
    return '';
  }
  const browser = BROWSERS.map(([pattern, name]) => {
    const match = pattern.exec(userAgent);
    return match ? `${name} ${match[1].split('.')[0]}` : undefined;
  }).find((item) => item != null);
  const system = SYSTEMS.find(([pattern]) => pattern.test(userAgent))?.[1];
  if (browser == null && system == null) {
    return userAgent;
  }
  // 小程序的请求带着微信的 User-Agent，另有 miniProgram 字样
  const miniProgram = /miniProgram/i.test(userAgent) ? ' (Mini Program)' : '';
  return [browser != null ? browser + miniProgram : undefined, system].filter((item) => item != null).join(' · ');
};
