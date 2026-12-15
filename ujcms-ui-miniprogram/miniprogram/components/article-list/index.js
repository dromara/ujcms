const { go } = require('../../utils/navigation');
Component({
  properties: { items: { type: Array, value: [] } },
  methods: {
    open(event) {
      go('article', { id: event.currentTarget.dataset.id });
    },
  },
});
