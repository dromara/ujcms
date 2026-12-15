const api = require('../../utils/api');
const { encryptPassword, validatePassword } = require('../../utils/password');
const { go } = require('../../utils/navigation');
const { field, cooldown, unload } = require('../../utils/page');
Page({
  data: {
    ready: false,
    enabled: false,
    verifyMode: 1,
    usernameMin: 4,
    usernameMax: 20,
    username: '',
    password: '',
    confirm: '',
    receiver: '',
    code: '',
    submitting: false,
    sending: false,
    cooldown: 0,
    completed: false,
    error: '',
    notice: '',
  },
  onLoad(options) {
    this._returnTo = options.returnTo;
    this.prepare();
  },
  onUnload: unload,
  async prepare() {
    try {
      const { config } = await getApp().bootstrap(true);
      this._register = config.register || {};
      this._security = config.security || {};
      if (!this._unloaded)
        this.setData({
          ready: true,
          enabled: !!this._register.enabled,
          verifyMode: Number(this._register.verifyMode || 1),
          usernameMin: Number(this._register.usernameMinLength || 4),
          usernameMax: Number(this._register.usernameMaxLength || 20),
        });
    } catch (error) {
      if (!this._unloaded) this.setData({ error: error.message });
    }
  },
  retry() {
    this.setData({ error: '' });
    this.prepare();
  },
  field(event) {
    if (event.currentTarget.dataset.field === 'receiver') {
      this._messageId = '';
      this.setData({ code: '' });
    }
    field.call(this, event);
  },
  login() {
    go('login', { returnTo: this._returnTo || '' }, true);
  },
  async sendCode() {
    if (this.data.sending || this.data.cooldown || this.data.submitting) return;
    this.setData({ sending: true, error: '' });
    const destination = this.data.receiver.trim();
    try {
      const email = this.data.verifyMode === 3;
      if (!(email ? /^[^@\s]+@[^@\s]+\.[^@\s]+$/ : /^1\d{10}$/).test(destination))
        throw new Error(email ? '请填写有效的邮箱地址。' : '请填写有效的手机号码。');
      const captcha = this.selectComponent('#captcha').answer();
      const response = await api.action('/sms/' + (email ? 'email' : 'mobile'), { receiver: destination, usage: 1, ...captcha });
      if (this._unloaded) return;
      if (response.status !== 0 || !response.result || !response.result.shortMessageId)
        throw new Error(response.message || '验证码发送失败。');
      if (this.data.receiver.trim() === destination) {
        this._messageId = response.result.shortMessageId;
        this._receiver = destination;
      }
      cooldown(this, 90);
      this.setData({ notice: '验证码已发送，请查收。' });
    } catch (error) {
      this.setData({ error: error.message });
    } finally {
      const captcha = this.selectComponent('#captcha');
      if (captcha) captcha.refresh();
      if (!this._unloaded) this.setData({ sending: false });
    }
  },
  async submit() {
    const d = this.data;
    if (!d.ready || !d.enabled || d.submitting || d.sending || d.completed) return;
    this.setData({ submitting: true, error: '', notice: '' });
    try {
      const username = d.username.trim();
      if (
        username.length < d.usernameMin ||
        username.length > d.usernameMax ||
        (this._register.usernameRegex && !new RegExp(this._register.usernameRegex).test(username))
      )
        throw new Error('用户名长度或格式不符合要求。');
      if (d.password !== d.confirm) throw new Error('两次输入的密码不一致。');
      validatePassword(d.password, this._security);
      if (!(await api.get('/user/username-not-exist', { username }))) throw new Error('用户名已存在，请更换用户名。');
      const body = { username, password: await encryptPassword(d.password) };
      if ([1, 2].includes(d.verifyMode)) Object.assign(body, this.selectComponent('#captcha').answer());
      else if ([3, 4].includes(d.verifyMode)) {
        if (!this._messageId || this._receiver !== d.receiver.trim() || !d.code.trim()) throw new Error('请先获取并填写验证码。');
        const kind = d.verifyMode === 3 ? 'email' : 'mobile';
        Object.assign(body, { [kind]: d.receiver.trim(), [kind + 'MessageId']: this._messageId, [kind + 'MessageValue']: d.code.trim() });
      } else throw new Error('当前注册验证方式暂不支持。');
      const response = await api.action('/register', body);
      if (![0, 100].includes(response.status)) throw new Error(response.message || '注册失败，请重试。');
      this.setData({ completed: true, password: '', confirm: '', code: '' });
      if (response.status === 100) this.setData({ notice: response.message || '注册成功，等待管理员审核。' });
      else go('login', { registered: '1', username, returnTo: this._returnTo || '' }, true);
    } catch (error) {
      this.setData({ error: error.message });
      const captcha = this.selectComponent('#captcha');
      if (captcha) captcha.refresh();
    } finally {
      if (!this._unloaded) this.setData({ submitting: false });
    }
  },
});
