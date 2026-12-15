const { go } = require('../../utils/navigation');
const { unload } = require('../../utils/page');
Page({
  data: { channels: [], loading: true, error: '' },
  onLoad() {
    this.reload();
  },
  onUnload: unload,
  onPullDownRefresh() {
    this.reload(true);
  },
  async reload(force = false) {
    this.setData({ loading: true, error: '' });
    try {
      const { channels } = await getApp().bootstrap(force);
      if (!this._unloaded) this.setData({ channels });
    } catch (error) {
      if (!this._unloaded) this.setData({ error: error.message });
    } finally {
      if (!this._unloaded) this.setData({ loading: false });
      wx.stopPullDownRefresh();
    }
  },
  open(event) {
    go('channel', { id: event.currentTarget.dataset.id });
  },
  retry() {
    this.reload(true);
  },
});
