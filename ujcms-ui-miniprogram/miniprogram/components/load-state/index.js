Component({
  properties: { loading: Boolean, error: String, empty: Boolean, more: Boolean, emptyText: { type: String, value: '暂无内容' } },
  methods: {
    retry() {
      this.triggerEvent('retry');
    },
    more() {
      this.triggerEvent('more');
    },
  },
});
