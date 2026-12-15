const api = require('../../utils/api');
const { go } = require('../../utils/navigation');
const { loadList, listData, unload } = require('../../utils/page');
Page({
  data: {
    ...listData,
    enabled: false,
    ready: false,
    types: [{ id: '', name: '全部类别' }],
    typeIndex: 0,
    replied: '',
    notice: '',
    filters: [
      { value: '', label: '全部' },
      { value: 'true', label: '已回复' },
      { value: 'false', label: '未回复' },
    ],
  },
  onLoad() {
    this.reload();
  },
  onUnload: unload,
  onShow() {
    if (getApp().globalData.messageSubmitted) {
      getApp().globalData.messageSubmitted = false;
      this.setData({ notice: '留言提交成功，等待管理员审核。' });
      this.reload();
    }
  },
  onPullDownRefresh() {
    this.reload();
  },
  onReachBottom() {
    if (this.data.enabled) this.loadMore();
  },
  async reload() {
    this.setData({ loading: true, error: '' });
    try {
      const { site } = await getApp().bootstrap(true);
      const enabled = !!(site.messageBoard && site.messageBoard.enabled);
      const types = enabled ? await api.get('/message-board-type') : [];
      if (this._unloaded) return;
      this.setData({ enabled, ready: true, types: [{ id: '', name: '全部类别' }].concat(types), typeIndex: 0 });
      if (enabled) await this.load(true);
      else this.setData({ loading: false, items: [] });
    } catch (error) {
      if (!this._unloaded) this.setData({ error: error.message, loading: false });
    } finally {
      wx.stopPullDownRefresh();
    }
  },
  load(reset) {
    const typeId = this.data.types[this.data.typeIndex].id;
    const isReplied = this.data.replied;
    return loadList(
      this,
      reset,
      (page) => api.get('/message-board/page', { typeId, isReplied, page, pageSize: 10 }),
      (item) => ({
        id: String(item.id),
        title: item.title,
        text: item.text,
        replied: item.replied,
        typeName: (item.type && item.type.name) || '',
        date: String(item.created || '').slice(0, 10),
      }),
    );
  },
  filter(event) {
    this.setData({ replied: event.currentTarget.dataset.value });
    this.load(true);
  },
  type(event) {
    this.setData({ typeIndex: Number(event.detail.value) });
    this.load(true);
  },
  open(event) {
    go('message', { id: event.currentTarget.dataset.id });
  },
  create() {
    go('message-create');
  },
  loadMore() {
    return this.load(false);
  },
  retry() {
    return this.data.pageNumber ? this.load(false) : this.reload();
  },
});
