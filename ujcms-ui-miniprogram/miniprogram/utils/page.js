const { pageData, appendUnique } = require('./content');

// One generation per refresh/filter change: a slow previous response cannot
// overwrite the current filter or append onto the wrong first page.
async function loadList(page, reset, fetcher, mapper = (item) => item) {
  if (page._unloaded || (!reset && (page.data.loading || !page.data.hasMore))) return;
  if (reset) page._listVersion = (page._listVersion || 0) + 1;
  const version = page._listVersion || 0;
  const number = reset ? 1 : page.data.pageNumber + 1;
  page.setData({ loading: true, error: '', ...(reset ? { items: [], hasMore: false, pageNumber: 0, total: 0 } : {}) });
  try {
    const response = await fetcher(number);
    if (page._unloaded || version !== (page._listVersion || 0)) return;
    const parsed = pageData(response, number, page._pageSize || 10);
    const items = parsed.items.map(mapper);
    page.setData({
      items: reset ? items : appendUnique(page.data.items, items),
      pageNumber: number,
      total: parsed.total,
      hasMore: parsed.hasMore,
    });
  } catch (error) {
    if (!page._unloaded && version === (page._listVersion || 0)) page.setData({ error: error.message || '加载失败，请重试。' });
  } finally {
    if (!page._unloaded && version === (page._listVersion || 0)) page.setData({ loading: false });
    wx.stopPullDownRefresh();
  }
}
const listData = { items: [], pageNumber: 0, hasMore: false, total: 0, loading: false, error: '' };
function field(event) {
  this.setData({ [event.currentTarget.dataset.field]: event.detail.value });
}
function cooldown(page, seconds) {
  clearInterval(page._timer);
  const deadline = Date.now() + seconds * 1000;
  page.setData({ cooldown: seconds });
  page._timer = setInterval(() => {
    const remaining = Math.max(0, Math.ceil((deadline - Date.now()) / 1000));
    page.setData({ cooldown: remaining });
    if (!remaining) clearInterval(page._timer);
  }, 1000);
}
function unload() {
  this._unloaded = true;
  clearInterval(this._timer);
}
module.exports = { loadList, listData, field, cooldown, unload };
