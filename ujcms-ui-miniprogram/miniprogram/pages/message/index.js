const api = require('../../utils/api');
const { go } = require('../../utils/navigation');
const { unload } = require('../../utils/page');
Page({
  data: { message: null, loading: true, error: '' },
  onLoad(options) {
    this._id = options.id;
    this.reload();
  },
  onUnload: unload,
  async reload() {
    this.setData({ loading: true, error: '' });
    try {
      if (!this._id) throw new Error('未指定留言。');
      const item = await api.get('/message-board/' + encodeURIComponent(this._id));
      if (!this._unloaded)
        this.setData({
          message: {
            title: item.title,
            text: item.text,
            replied: item.replied,
            replyText: item.replyText,
            date: String(item.created || '').slice(0, 10),
            replyDate: String(item.replyDate || '').slice(0, 10),
            typeName: (item.type && item.type.name) || '',
          },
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
  back() {
    go('messages');
  },
});
