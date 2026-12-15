const api = require('../../utils/api');
const { go } = require('../../utils/navigation');
const { unload } = require('../../utils/page');
Page({
  data: { user: null, loading: true, error: '', registerEnabled: false, messageEnabled: false, loggingOut: false },
  onShow() {
    this.reload();
  },
  onUnload: unload,
  async reload() {
    this.setData({ loading: true, error: '' });
    try {
      const [user, { config, site }] = await Promise.all([api.me(), getApp().bootstrap(true)]);
      if (!this._unloaded)
        this.setData({
          user: user ? { username: user.username, nickname: user.nickname || '' } : null,
          registerEnabled: !!(config.register && config.register.enabled),
          messageEnabled: !!(site.messageBoard && site.messageBoard.enabled),
        });
    } catch (error) {
      if (!this._unloaded) this.setData({ error: error.message });
    } finally {
      if (!this._unloaded) this.setData({ loading: false });
    }
  },
  retry() {
    this.reload();
  },
  login() {
    go('login');
  },
  register() {
    go('register');
  },
  messages() {
    go('messages');
  },
  create() {
    go('message-create');
  },
  async logout() {
    if (this.data.loggingOut) return;
    this.setData({ loggingOut: true, error: '' });
    try {
      await api.logout();
    } catch (_) {
      this.setData({ error: '已退出本机账号，服务器会话撤销失败。请检查网络。' });
    } finally {
      if (!this._unloaded) this.setData({ user: null, loggingOut: false });
    }
  },
});
