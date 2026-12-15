const api = require('../../utils/api');
const content = require('../../utils/content');
const { loadList, listData, field, unload } = require('../../utils/page');
function day(date) {
  return date.getFullYear() + '-' + String(date.getMonth() + 1).padStart(2, '0') + '-' + String(date.getDate()).padStart(2, '0');
}
Page({
  data: {
    ...listData,
    q: '',
    channels: [{ id: '', name: '全部栏目' }],
    channelIndex: 0,
    beginPublishDate: '',
    endPublishDate: '',
    searched: false,
  },
  onLoad() {
    this.loadChannels();
  },
  async loadChannels() {
    try {
      const { channels } = await getApp().bootstrap();
      if (!this._unloaded) this.setData({ channels: [{ id: '', name: '全部栏目' }].concat(channels), channelError: '' });
    } catch (error) {
      if (!this._unloaded) this.setData({ channelError: error.message });
    }
  },
  onUnload: unload,
  field,
  channel(event) {
    this.setData({ channelIndex: Number(event.detail.value) });
  },
  preset(event) {
    const days = Number(event.currentTarget.dataset.days);
    const now = new Date();
    const begin = new Date(now);
    begin.setDate(begin.getDate() - days);
    this.setData({ beginPublishDate: days ? day(begin) : '', endPublishDate: days ? day(now) : '' });
  },
  search() {
    const q = this.data.q.trim();
    if (!q) {
      this.setData({ error: '请输入搜索关键词。' });
      return;
    }
    if (this.data.beginPublishDate && this.data.endPublishDate && this.data.beginPublishDate > this.data.endPublishDate) {
      this.setData({ error: '开始日期不能晚于结束日期。' });
      return;
    }
    this._query = {
      q,
      channelId: this.data.channels[this.data.channelIndex].id,
      beginPublishDate: this.data.beginPublishDate,
      endPublishDate: this.data.endPublishDate,
      isOperatorAnd: true,
      fragmentSize: 200,
      dateExpScale: 365,
    };
    this.setData({ searched: true });
    return this.load(true);
  },
  load(reset) {
    const query = { ...this._query };
    return loadList(this, reset, (page) => api.get('/article/es/page', { ...query, page, pageSize: 10 }), content.article);
  },
  loadMore() {
    if (this.data.searched) return this.load(false);
  },
  onReachBottom() {
    this.loadMore();
  },
  retry() {
    return this.data.pageNumber ? this.load(false) : this.search();
  },
});
