import { queryFrontLoginCode } from '@/api/personal';

// 须传完整地址（fullUrl / dynamicFullUrl）：接口的 url 为站点相对路径，直接打开会落在控制台自身域名下
export const openArticleLink = async (status: number, fullUrl: string, dynamicFullUrl: string) => {
  if (status === 0 || status === 1) {
    window.open(fullUrl);
    return;
  }
  // 未发布的文章以预览方式打开：先凭前台登录码在前台建立当前用户的会话，再转到文章页。登录码 60 秒有效、调不了接口，
  // 地址里不放访问令牌（地址会进访问日志和浏览器历史）。
  // 窗口须在点击时立刻打开、拿到登录码后再填地址：等接口返回后才 window.open，浏览器会当作弹出窗口拦截
  const win = window.open('', '_blank');
  try {
    const { code } = await queryFrontLoginCode();
    const previewUrl = dynamicFullUrl + '?preview=true';
    const index = previewUrl.lastIndexOf('/', previewUrl.lastIndexOf('/') - 1);
    const loginUrl = `${previewUrl.substring(0, index)}/auth/jwt/login?code=${encodeURIComponent(code)}&redirectUri=${encodeURIComponent(previewUrl)}`;
    if (win) {
      win.location.href = loginUrl;
    } else {
      window.open(loginUrl);
    }
  } catch (e) {
    win?.close();
    throw e;
  }
};

/** 状态标签的类型：与文章列表的状态列一致（0 已发布 → success，1 已归档 → primary，20/21 → warning，22 已退回 → danger，其余 info） */
export const articleStatusTagType = (status: number): 'success' | 'primary' | 'warning' | 'danger' | 'info' => {
  if (status === 0) return 'success';
  if (status === 1) return 'primary';
  if (status === 20 || status === 21) return 'warning';
  if (status === 22) return 'danger';
  return 'info';
};
