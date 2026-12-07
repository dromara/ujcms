<script setup lang="ts">
import type { Article, PagedModel } from '#shared/types/api';
import { fetchArticlePage } from '~/api/article';
import { fetchBlockItems } from '~/api/block';

/**
 * Homepage — a plain headless-API composition: focus-block hero
 * (`/api/block-item?block=focus`) + latest-articles list (`/api/article/page`)
 * + hot-news aside. Everything is fetched during SSR from the same public
 * REST API that mobile apps and mini-programs consume; there is no
 * SSR-special backend endpoint behind this page.
 */
const { session } = useSessionState();
const siteId = computed(() => session.value.site?.id);
const pageSize = 10;
const articleParams = computed(() => ({
  siteId: siteId.value,
  channel: 'news',
  isIncludeSubChannel: true,
  orderBy: 'publishDate_desc',
  pageSize,
}));

const { data } = await useAsyncData(
  () => `home-${siteId.value ?? 'none'}`,
  async () => {
    const [focusItems, latest] = await Promise.all([
      fetchBlockItems({ siteId: siteId.value, block: 'focus', isEnabled: true, limit: 4 }),
      fetchArticlePage({ ...articleParams.value, page: 1 }),
    ]);
    return { focusItems, latest };
  },
  { default: () => ({ focusItems: [], latest: { content: [] } }) },
);

const focusItems = computed(() => data.value.focusItems);
const latest = ref<Article[]>([]);
const currentPage = ref(1);
const hasMore = ref(false);
const loading = ref(false);
const loadError = ref(false);

function hasNextPage(page: PagedModel<Article>, number: number) {
  return page.content.length > 0 && number < toPageInt(page.page?.totalPages, page.content.length === pageSize ? number + 1 : number);
}

watch(
  () => data.value.latest,
  (page) => {
    latest.value = [...page.content];
    currentPage.value = 1;
    hasMore.value = hasNextPage(page, 1);
    loading.value = false;
    loadError.value = false;
  },
  { immediate: true },
);

async function loadMore() {
  if (loading.value || !hasMore.value) return;
  loading.value = true;
  loadError.value = false;
  const initialData = data.value;
  const nextPage = currentPage.value + 1;
  try {
    const page = await fetchArticlePage({ ...articleParams.value, page: nextPage }, { throwOnError: true });
    if (data.value !== initialData) return;
    // Publishing new content between clicks can shift page boundaries.
    const ids = new Set(latest.value.map((article) => article.id));
    latest.value = [...latest.value, ...page.content.filter((article) => !ids.has(article.id))];
    currentPage.value = nextPage;
    hasMore.value = hasNextPage(page, nextPage);
  } catch {
    if (data.value === initialData) loadError.value = true;
  } finally {
    if (data.value === initialData) loading.value = false;
  }
}
</script>

<template>
  <div class="mx-auto mt-6 grid max-w-6xl grid-cols-1 gap-8 px-4 lg:grid-cols-3">
    <div class="space-y-8 lg:col-span-2">
      <HeroCarousel :items="focusItems" />

      <section aria-labelledby="latest-articles-heading" :aria-busy="loading">
        <h2 id="latest-articles-heading" class="mb-2 border-b border-cms-border pb-2 text-lg font-semibold">最新文章</h2>
        <p v-if="latest.length === 0" class="rounded-md border border-cms-border bg-cms-surface p-8 text-center text-sm text-cms-content-muted">暂无文章</p>
        <ul v-else class="divide-y divide-cms-border">
          <ArticleListItem v-for="article in latest" :key="article.id" :article="article" />
        </ul>
        <div v-if="latest.length > 0" class="mt-4 text-center">
          <p v-if="loadError" role="alert" class="mb-2 text-sm text-red-600">加载失败，请重试</p>
          <button
            type="button"
            :disabled="loading || !hasMore"
            class="rounded border border-cms-primary px-4 py-1.5 text-sm text-cms-primary transition-colors enabled:hover:bg-cms-primary enabled:hover:text-white disabled:cursor-default disabled:opacity-60"
            @click="loadMore"
          >
            {{ loading ? '加载中...' : hasMore ? '点击加载更多' : '没有更多了' }}
          </button>
          <p class="sr-only" role="status">已加载 {{ latest.length }} 篇文章</p>
        </div>
      </section>
    </div>

    <aside class="hidden space-y-6 lg:col-span-1 lg:block">
      <HotNews :site-id="siteId" />
    </aside>
  </div>
</template>
