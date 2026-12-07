<script setup lang="ts">
import type { Channel } from '#shared/types/api';

import type { BreadcrumbItem } from '~/components/AppBreadcrumb.vue';

const props = defineProps<{ channel: Channel }>();

const items = computed<BreadcrumbItem[]>(() => {
  const paths = props.channel.paths?.length ? props.channel.paths : [props.channel];
  return [{ label: '首页', href: '/' }, ...paths.map((channel) => ({ label: channel.name ?? '未命名', href: channel.url ?? `/channel/${channel.slug ?? channel.id}` }))];
});
</script>

<template>
  <div class="bg-slate-100">
    <AppBreadcrumb :items="items" />
  </div>
  <div class="mx-auto mt-6 max-w-6xl px-4">
    <article class="space-y-4">
      <h1 class="font-display text-2xl font-bold">{{ channel.name }}</h1>
      <!-- Channel HTML is sanitized by the backend, as with article bodies. -->
      <div v-if="channel.text" class="article-body max-w-none" v-html="channel.text" />
    </article>
  </div>
  <ChannelViewCounter :key="channel.id" :channel-id="channel.id" />
</template>
