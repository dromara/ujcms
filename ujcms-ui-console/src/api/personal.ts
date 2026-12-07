import axios from '@/utils/request';

export const updatePersonalPassword = async (data: Record<string, any>): Promise<any> => (await axios.post('/backend/core/personal/password?_method=put', data)).data;
// 前台登录码：预览未发布的文章时，凭它在前台以当前用户建立会话。60 秒有效，代替访问令牌出现在地址里
export const queryFrontLoginCode = async (): Promise<{ code: string; expiresIn: string }> => (await axios.post('/backend/core/personal/front-login-code')).data;

// 自己的登录：账号现在保持着的登录（控制台和应用）。每个后台用户都可以看、可以结束自己的登录，接口只要求 backend 权限
export const queryOwnSessions = async (): Promise<{ currentId: string; sessions: any[] }> => (await axios.get('/backend/core/personal/sessions')).data;
export const endOwnSession = async (id: string): Promise<any> => (await axios.post(`/backend/core/personal/sessions/${id}?_method=delete`)).data;
export const endOtherSessions = async (): Promise<any> => (await axios.post('/backend/core/personal/sessions?_method=delete')).data;

export const querySystemInfo = async (): Promise<any> => (await axios.get('/backend/core/homepage/system-info')).data;
export const querySystemMonitor = async (): Promise<any> => (await axios.get('/backend/core/homepage/system-monitor')).data;
export const querySystemLoad = async (): Promise<any> => (await axios.get('/backend/core/homepage/system-load')).data;
export const queryGeneratedKey = async (): Promise<any> => (await axios.get('/backend/core/homepage/generated-key')).data;
export const queryContentStat = async (): Promise<any> => (await axios.get('/backend/core/homepage/content-stat')).data;

// 控制台偏好（docs/spec/console-shell）：每个后台用户读写自己的偏好，接口只要求 backend 权限
export const queryPreferences = async (): Promise<any> => (await axios.get('/backend/core/personal/preferences')).data;
export const updatePreferences = async (data: Record<string, any>): Promise<any> => (await axios.post('/backend/core/personal/preferences?_method=put', data)).data;
