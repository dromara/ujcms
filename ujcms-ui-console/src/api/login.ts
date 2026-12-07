import axios from '@/utils/request';

export interface LoginParam {
  username: string;
  password: string;
  captcha?: string;
  captchaToken?: string;
}

export interface SecondFactorVerifyParam {
  mfaToken: string;
  // 短信验证码才有；动态口令不填
  shortMessageId?: string;
  code: string;
}

export interface ConfirmPasswordParam {
  password: string;
  captcha?: string;
  captchaToken?: string;
}

// 控制台的登录接口（/auth/console/*）。登录成功后凭据在服务端写入的 HttpOnly 会话 Cookie 里，响应体里没有，
// 控制台也不保存任何凭据。这一组接口要求 JSON 请求体，所以没有参数的也传一个空对象
export const accountLogin = async (data: LoginParam): Promise<any> => (await axios.post('/auth/console/login', data)).data;
export const accountLogout = async (): Promise<any> => (await axios.post('/auth/console/logout', {})).data;
// 敏感操作的再次验证：验证通过后，被挡回的请求由 request.ts 重发
export const confirmPassword = async (data: ConfirmPasswordParam): Promise<any> => (await axios.post('/auth/console/confirm', data)).data;
export const queryBackendState = async (): Promise<any> => (await axios.get('/env/backend-state')).data;
export const queryCurrentSiteList = async (): Promise<any> => (await axios.get('/env/current-site-list')).data;
export const queryClientPublicKey = async (): Promise<any> => (await axios.get('/env/client-public-key')).data;
export const queryConfig = async (): Promise<any> => (await axios.get('/env/config')).data;
export const queryCaptcha = async (): Promise<any> => (await axios.get('/captcha')).data;
export const queryIsDisplayCaptcha = async (): Promise<any> => (await axios.get('/captcha/is-display')).data;
// 双因子登录：口令通过后登录接口返回 status 1020 与 mfaToken、验证方式 method。
// sms：凭 mfaToken 发送、校验短信验证码，验证码发往账号登记的手机号码；totp：直接校验验证器 App 上的动态口令
export const sendSecondFactorCode = async (mfaToken: string): Promise<any> => (await axios.post('/auth/console/mfa/send', { mfaToken })).data;
// 登记动态口令（登录接口的 result.setupRequired 为真时）：返回密钥 secret 和生成二维码的地址 uri，每次调用都换一个新的
export const setupSecondFactorTotp = async (mfaToken: string): Promise<any> => (await axios.post('/auth/console/totp/setup', { mfaToken })).data;
export const verifySecondFactorCode = async (data: SecondFactorVerifyParam): Promise<any> => (await axios.post('/auth/console/mfa/verify', data)).data;
export const tryCaptcha = async (token: string, captcha: string): Promise<any> => (await axios.get('/captcha/try', { params: { token, captcha } })).data;
export const updatePassword = async (data: Record<string, any>): Promise<any> => (await axios.post('/update-password?_method=put', data)).data;
