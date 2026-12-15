const api = require('../../utils/api');
const { encryptPassword, validatePassword } = require('../../utils/password');
const nav = require('../../utils/navigation');
const { field, cooldown, unload } = require('../../utils/page');
Page({
  data: {
    username: '',
    password: '',
    newPassword: '',
    confirmPassword: '',
    showPassword: false,
    code: '',
    challenge: false,
    // Second factor: `sms` (a code sent to the mobile on file) or `totp` (the code an authenticator app shows).
    totp: false,
    maskedMobile: '',
    changePassword: false,
    captchaRequired: false,
    submitting: false,
    sending: false,
    cooldown: 0,
    ready: false,
    registerEnabled: false,
    error: '',
    notice: '',
  },
  onLoad(options) {
    this._returnTo = options.returnTo;
    this.setData({ username: options.username || '', notice: options.registered === '1' ? '注册成功，请登录。' : '' });
    this.prepare();
  },
  onUnload: unload,
  field,
  async prepare() {
    try {
      const [{ config }, captchaRequired] = await Promise.all([getApp().bootstrap(true), api.get('/captcha/is-display')]);
      this._security = config.security || {};
      if (!this._unloaded) this.setData({ ready: true, registerEnabled: !!(config.register && config.register.enabled), captchaRequired });
    } catch (error) {
      if (!this._unloaded) this.setData({ error: error.message });
    }
  },
  retry() {
    this.setData({ error: '' });
    this.prepare();
  },
  visibility(event) {
    this.setData({ showPassword: event.detail.value });
  },
  register() {
    nav.go('register', { returnTo: this._returnTo || '' }, true);
  },
  resetChallenge() {
    this._challenge = null;
    this._messageId = '';
    clearInterval(this._timer);
    this.setData({ challenge: false, totp: false, code: '', cooldown: 0, notice: '', error: '' });
  },
  async sendCode() {
    if (!this._challenge || this.data.sending || this.data.cooldown) return;
    this.setData({ sending: true, error: '' });
    try {
      const response = await api.action('/auth/jwt/mfa/send', { mfaToken: this._challenge.mfaToken });
      if (this._unloaded) return;
      if (response.status === 1021) {
        this.resetChallenge();
        throw new Error(response.message || '验证已过期，请重新登录。');
      }
      if (response.status !== 0 || !response.result || !response.result.shortMessageId)
        throw new Error(response.message || '验证码发送失败。');
      this._messageId = response.result.shortMessageId;
      cooldown(this, Number(response.result.cooldownSeconds) || 90);
      this.setData({ notice: '验证码已发送，请查收。' });
    } catch (error) {
      if (!this._unloaded) this.setData({ error: error.message });
    } finally {
      if (!this._unloaded) this.setData({ sending: false });
    }
  },
  async submit() {
    const d = this.data;
    if (d.submitting || !d.ready) return;
    this.setData({ submitting: true, error: '', notice: '' });
    try {
      if (d.changePassword) {
        if (d.newPassword !== d.confirmPassword) throw new Error('两次输入的密码不一致。');
        validatePassword(d.newPassword, this._security);
        // The login that asked for the change has already checked the old password and handed back a change token
        // (ten minutes, one use): the new password goes with it, the old one is not sent again.
        const response = await api.action('/update-password', { changeToken: this._changeToken, newPassword: await encryptPassword(d.newPassword) }, 'PUT');
        if (response.status !== 0) throw new Error(response.message || '密码修改失败，请重新登录后再试。');
        this._changeToken = null;
        this.setData({
          password: '',
          newPassword: '',
          confirmPassword: '',
          changePassword: false,
          notice: '密码已修改，请使用新密码登录。',
        });
        return;
      }
      let response;
      if (this._challenge) {
        // An authenticator code needs nothing sent first: only the SMS factor has a message id.
        if (d.totp) {
          if (!d.code.trim()) throw new Error('请填写验证器 App 上的动态口令。');
        } else if (!this._messageId || !d.code.trim()) {
          throw new Error('请先获取并填写短信验证码。');
        }
        response = await api.action('/auth/jwt/mfa/verify', {
          mfaToken: this._challenge.mfaToken,
          code: d.code.trim(),
          ...(d.totp ? {} : { shortMessageId: this._messageId }),
        });
      } else {
        if (!d.username.trim() || !d.password) throw new Error('请输入用户名和密码。');
        const required = await api.get('/captcha/is-display');
        if (required && !d.captchaRequired) {
          this.setData({ captchaRequired: true });
          throw new Error('请填写图形验证码后再次登录。');
        }
        const captcha = required ? this.selectComponent('#captcha').answer() : {};
        response = await api.action('/auth/jwt/login', {
          username: d.username.trim(),
          password: await encryptPassword(d.password),
          browser: false,
          ...captcha,
        });
      }
      if (this._unloaded) return;
      if (response.status === 1020) {
        this._challenge = response.result;
        const totp = response.result.method === 'totp';
        this.setData({
          challenge: true,
          totp,
          maskedMobile: response.result.maskedMobile || '',
          code: '',
          password: '',
          notice: totp ? '请输入动态口令。' : response.message || '请完成短信验证。',
        });
        return;
      }
      if ([1010, 1011].includes(response.status)) {
        // Kept on the page instance, not in `data`: it never reaches the view layer.
        this._changeToken = response.result && response.result.changeToken;
        if (!this._changeToken) throw new Error(response.message || '请先修改密码。');
        this.resetChallenge();
        this.setData({ changePassword: true, password: '', notice: response.message || '请先修改密码。' });
        return;
      }
      if (response.status !== 0) {
        if (response.status === 1021) this.resetChallenge();
        throw new Error(response.message || '登录失败，请重试。');
      }
      api.saveSession(response.result);
      this.setData({ password: '', code: '' });
      nav.afterLogin(this._returnTo);
    } catch (error) {
      if (!this._unloaded) this.setData({ error: error.message });
      const captcha = this.selectComponent('#captcha');
      if (captcha) captcha.refresh();
    } finally {
      if (!this._unloaded) this.setData({ submitting: false });
    }
  },
});
