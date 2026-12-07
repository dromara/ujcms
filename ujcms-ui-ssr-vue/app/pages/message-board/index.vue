<script setup lang="ts">
import { fetchMessagePage, fetchMessageTypes } from '~/api/message-board';

useSeoMeta({ title: '留言板' });
const route = useRoute();
const { session } = useSessionState();
const enabled = computed(() => !!session.value.site?.messageBoard?.enabled);
const typeId = computed(() => pickQueryString(route.query.typeId));
const replied = computed(() => (['true', 'false'].includes(pickQueryString(route.query.isReplied)) ? pickQueryString(route.query.isReplied) : ''));
const currentPage = computed(() => parsePageParam(route.query.page));
const filters = [
  { value: '', label: '全部留言' },
  { value: 'true', label: '已回复' },
  { value: 'false', label: '未回复' },
];
const { data, error, status, refresh } = await useAsyncData(
  () => `message-board-${session.value.site?.id}-${typeId.value}-${replied.value}-${currentPage.value}`,
  async () => {
    if (!enabled.value) return { types: [], page: { content: [], page: undefined } };
    const [types, page] = await Promise.all([
      fetchMessageTypes(session.value.site?.id),
      fetchMessagePage({ siteId: session.value.site?.id, typeId: typeId.value || undefined, isReplied: replied.value || undefined, page: currentPage.value, pageSize: 10 }),
    ]);
    return { types, page };
  },
);
const extraSearch = computed(() => {
  const params = new URLSearchParams();
  if (typeId.value) params.set('typeId', typeId.value);
  if (replied.value) params.set('isReplied', replied.value);
  return params.toString();
});
const filterLink = (key: string, value: string) => {
  const query = { typeId: typeId.value || undefined, isReplied: replied.value || undefined, [key]: value || undefined };
  return { path: '/message-board', query };
};
const filterClass = (active: boolean) => ['rounded px-3 py-1.5 text-sm', active ? 'bg-cms-primary text-white' : 'text-cms-primary hover:bg-blue-50'];
</script>

<template>
  <MessageBoardShell title="留言板">
    <p v-if="route.query.submitted === '1'" role="status" class="form-success">留言提交成功，等待管理员审核。</p>
    <div v-if="error" role="alert" class="form-error">留言加载失败，请稍后重试。<button class="ml-3 underline" @click="refresh()">重试</button></div>
    <template v-else>
      <nav aria-label="回复状态" class="flex flex-wrap gap-2">
        <NuxtLink
          v-for="filter in filters"
          :key="filter.value"
          :to="filterLink('isReplied', filter.value)"
          :class="filterClass(replied === filter.value)"
          :aria-current="replied === filter.value ? 'true' : undefined"
          >{{ filter.label }}</NuxtLink
        >
      </nav>
      <nav aria-label="留言类别" class="flex flex-wrap gap-2">
        <NuxtLink :to="filterLink('typeId', '')" :class="filterClass(!typeId)" :aria-current="!typeId ? 'true' : undefined">全部类别</NuxtLink>
        <NuxtLink
          v-for="type in data?.types"
          :key="type.id"
          :to="filterLink('typeId', type.id)"
          :class="filterClass(typeId === type.id)"
          :aria-current="typeId === type.id ? 'true' : undefined"
          >{{ type.name }}</NuxtLink
        >
      </nav>
      <p v-if="status === 'pending'" role="status" class="py-10 text-center text-cms-content-muted">正在加载留言…</p>
      <div v-else-if="data?.page.content.length" class="divide-y divide-cms-border">
        <article v-for="message in data.page.content" :key="message.id" class="space-y-3 py-5">
          <div class="flex items-start justify-between gap-4">
            <h2 class="flex min-w-0 flex-wrap items-center gap-2">
              <span v-if="message.type?.name" class="rounded bg-blue-50 px-2 py-0.5 text-xs text-blue-700">{{ message.type.name }}</span>
              <NuxtLink :to="`/message-board/${message.id}`" class="break-words hover:text-cms-primary">{{ message.title }}</NuxtLink>
            </h2>
            <span :class="['shrink-0 rounded px-2 py-0.5 text-xs', message.replied ? 'bg-green-100 text-green-700' : 'bg-slate-100 text-slate-600']">{{
              message.replied ? '已回复' : '未回复'
            }}</span>
          </div>
          <p class="line-clamp-2 break-words text-sm text-cms-content-muted">{{ message.text }}</p>
          <div class="flex justify-between gap-4 text-xs text-cms-content-muted">
            <span>{{ message.user?.nickname || message.user?.username || '匿名用户' }}</span>
            <time :datetime="message.created">{{ message.created?.slice(0, 10) }}</time>
          </div>
        </article>
      </div>
      <p v-else role="status" class="py-12 text-center text-cms-content-muted">暂无符合条件的留言。</p>
      <AppPagination
        v-if="toPageInt(data?.page.page?.totalPages, 0) > 1"
        :current-page="currentPage"
        :total-pages="toPageInt(data?.page.page?.totalPages, 1)"
        base-path="/message-board"
        :extra-search="extraSearch"
      />
    </template>
  </MessageBoardShell>
</template>
