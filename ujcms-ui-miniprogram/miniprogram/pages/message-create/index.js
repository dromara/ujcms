const api = require('../../utils/api');
const { go } = require('../../utils/navigation');
const { field, unload } = require('../../utils/page');
Page({
  data: {
    loading: true,
    ready: false,
    enabled: false,
    loginRequired: false,
    types: [],
    typeIndex: 0,
    title: '',
    text: '',
    contact: '',
    phone: '',
    email: '',
    open: true,
    submitting: false,
    completed: false,
    error: '',
  },
  onLoad() {
    this.reload();
  },
  onUnload: unload,
  async reload() {
    this.setData({ loading: true, error: '', ready: false });
    try {
      const [{ site }, user] = await Promise.all([getApp().bootstrap(true), api.me()]);
      this._siteId = site.id;
      const enabled = !!(site.messageBoard && site.messageBoard.enabled);
      const types = enabled ? await api.get('/message-board-type', { siteId: site.id }) : [];
      if (!this._unloaded)
        this.setData({ ready: true, enabled, loginRequired: enabled && !!site.messageBoard.loginRequired && !user, types, typeIndex: 0 });
    } catch (error) {
      if (!this._unloaded) this.setData({ error: error.message });
    } finally {
      if (!this._unloaded) this.setData({ loading: false });
    }
  },
  field,
  type(event) {
    this.setData({ typeIndex: Number(event.detail.value) });
  },
  visibility(event) {
    this.setData({ open: event.detail.value });
  },
  login() {
    go('login', { returnTo: 'message-create' }, true);
  },
  register() {
    go('register', { returnTo: 'message-create' }, true);
  },
  retry() {
    this.reload();
  },
  async submit() {
    const d = this.data;
    if (d.submitting || d.completed || !d.ready || !d.enabled || d.loginRequired) return;
    this.setData({ submitting: true, error: '' });
    try {
      if (!d.title.trim() || !d.text.trim()) throw new Error('请填写留言标题和内容。');
      if (!d.types[d.typeIndex]) throw new Error('请选择留言类别。');
      if (d.email && !/^[^@\s]+@[^@\s]+\.[^@\s]+$/.test(d.email)) throw new Error('请填写有效的邮箱地址。');
      const captcha = this.selectComponent('#captcha').answer();
      await api.action(
        '/message-board',
        {
          siteId: this._siteId,
          typeId: d.types[d.typeIndex].id,
          title: d.title.trim(),
          text: d.text.trim(),
          contact: d.contact,
          phone: d.phone,
          email: d.email,
          open: d.open,
          website: '',
          ...captcha,
        },
        'POST',
        true,
      );
      this.setData({ completed: true, title: '', text: '', contact: '', phone: '', email: '' });
      getApp().globalData.messageSubmitted = true;
      go('messages');
    } catch (error) {
      this.setData({ error: error.message, ...(error.status === 401 ? { loginRequired: true } : {}) });
      const captcha = this.selectComponent('#captcha');
      if (captcha) captcha.refresh();
    } finally {
      if (!this._unloaded) this.setData({ submitting: false });
    }
  },
});
