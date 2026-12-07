<script setup lang="ts">
defineProps<{ title: string; intro: string; tab: 'login' | 'register' }>();
const route = useRoute();
const returnTo = computed(() => safeReturnTo(route.query.returnTo));
</script>

<template>
  <div class="bg-slate-50 px-4 py-12 sm:py-16">
    <section class="mx-auto max-w-md rounded-xl border border-cms-border bg-white p-6 shadow-sm sm:p-8">
      <h1 class="font-display text-2xl font-bold">{{ title }}</h1>
      <p class="mt-2 text-sm leading-6 text-cms-content-muted">{{ intro }}</p>
      <nav aria-label="账号" class="my-6 flex border-b border-cms-border">
        <NuxtLink
          v-for="item in [
            { path: 'login', label: '登录' },
            { path: 'register', label: '注册' },
          ]"
          :key="item.path"
          :to="{ path: `/${item.path}`, query: { returnTo } }"
          :class="['flex-1 border-b-2 py-3 text-center', tab === item.path ? 'border-cms-primary font-semibold text-cms-primary' : 'border-transparent text-cms-content-muted']"
          >{{ item.label }}</NuxtLink
        >
      </nav>
      <slot />
    </section>
  </div>
</template>
