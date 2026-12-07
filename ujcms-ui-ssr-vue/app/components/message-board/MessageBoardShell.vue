<script setup lang="ts">
defineProps<{ title: string; detail?: boolean }>();
const { session } = useSessionState();
</script>

<template>
  <div>
    <div class="bg-slate-100">
      <AppBreadcrumb :items="[{ label: '首页', href: '/' }, { label: '留言板', href: detail ? '/message-board' : undefined }, ...(detail ? [{ label: title }] : [])]" />
    </div>
    <div class="mx-auto max-w-6xl space-y-5 px-4 pt-6 pb-12">
      <div class="flex items-center justify-between gap-4 border-b border-cms-border pb-3">
        <h1 class="flex items-center gap-2 font-display text-2xl font-bold">
          <svg class="size-6 shrink-0 text-cms-primary" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" aria-hidden="true">
            <path d="M4 3h16v17l-4-4H4zM7 7h10M7 10h10M7 13h10" />
          </svg>
          {{ title }}
        </h1>
        <NuxtLink v-if="detail" to="/message-board" class="shrink-0 text-sm text-cms-primary">返回列表</NuxtLink>
        <NuxtLink v-else-if="session.site?.messageBoard?.enabled" to="/message-board/create" class="form-button shrink-0 text-sm">我要留言</NuxtLink>
      </div>
      <p v-if="!session.site" role="alert" class="form-error">暂时无法加载站点信息，请刷新后重试。</p>
      <p v-else-if="!session.site.messageBoard?.enabled" role="status" class="py-12 text-center text-cms-content-muted">留言板暂未开放。</p>
      <slot v-else />
    </div>
  </div>
</template>
