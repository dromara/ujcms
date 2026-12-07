<script setup lang="ts">
import { ApiFetchError } from '~/api/http';
import { fetchMessage } from '~/api/message-board';

const route = useRoute();
const id = computed(() => String(route.params.id));
if (!/^\d+$/.test(id.value)) throw createError({ statusCode: 404, statusMessage: '留言不存在' });
const { data: message, error } = await useAsyncData(
  () => `message-${id.value}`,
  async () => {
    try {
      return await fetchMessage(id.value);
    } catch (e) {
      throw createError({ statusCode: e instanceof ApiFetchError ? e.status : 502, statusMessage: '无法加载留言' });
    }
  },
);
if (error.value) throw createError({ statusCode: error.value.statusCode ?? 502, message: '无法加载留言，请稍后重试。' });
if (!message.value) throw createError({ statusCode: 404, statusMessage: '留言不存在或尚未审核' });
useSeoMeta({ title: () => message.value?.title || '留言详情' });
</script>

<template>
  <MessageBoardShell title="留言详情" detail>
    <article v-if="message" class="space-y-6">
      <div class="space-y-3">
        <div class="flex items-center gap-3 text-sm">
          <span class="rounded bg-blue-50 px-2 py-1 text-blue-700">{{ message.type?.name }}</span
          ><span class="text-cms-content-muted">{{ message.replied ? '已回复' : '未回复' }}</span>
        </div>
        <h2 class="text-xl font-semibold break-words">{{ message.title }}</h2>
        <p class="text-sm text-cms-content-muted">
          {{ message.user?.nickname || message.user?.username || '匿名用户' }} · <time :datetime="message.created">{{ message.created?.slice(0, 10) }}</time>
        </p>
      </div>
      <p class="leading-8 break-words whitespace-pre-wrap">{{ message.text }}</p>
      <section v-if="message.replied" class="space-y-3 rounded-lg border border-cms-border bg-slate-50 p-5">
        <h3 class="font-semibold text-cms-primary">管理员回复</h3>
        <!-- Reply HTML is sanitized by the backend's HtmlParser in MessageBoardService. -->
        <div class="article-body" v-html="message.replyText" />
        <p class="text-xs text-cms-content-muted">{{ message.replyUser?.nickname || message.replyUser?.username }} · {{ message.replyDate?.slice(0, 10) }}</p>
      </section>
      <p v-else class="text-sm text-cms-content-muted">管理员尚未回复，请耐心等待。</p>
    </article>
  </MessageBoardShell>
</template>
