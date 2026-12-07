<script setup lang="ts">
import type { BlockItem } from '#shared/types/api';

const props = defineProps<{ items: BlockItem[] }>();

const active = ref(0);
const hovered = ref(false);
const focused = ref(false);
const paused = ref(false);
const reducedMotion = ref(false);
const hidden = ref(false);
const canPlay = computed(() => props.items.length > 1 && !hovered.value && !focused.value && !paused.value && !reducedMotion.value && !hidden.value);
let mounted = false;
let timer: ReturnType<typeof setInterval> | undefined;
let motionQuery: MediaQueryList | undefined;

function stop() {
  clearInterval(timer);
  timer = undefined;
}

function start() {
  stop();
  if (mounted && canPlay.value) {
    timer = setInterval(() => {
      active.value = (active.value + 1) % props.items.length;
    }, 5000);
  }
}

function go(index: number) {
  if (props.items.length < 2) return;
  active.value = (index + props.items.length) % props.items.length;
  start();
}

function onFocusOut(event: FocusEvent) {
  if (!(event.currentTarget as HTMLElement).contains(event.relatedTarget as Node | null)) focused.value = false;
}

function updateMotion() {
  reducedMotion.value = motionQuery?.matches ?? false;
}

function updateVisibility() {
  hidden.value = document.hidden;
}

watch(canPlay, start);
watch(
  () => props.items,
  () => {
    active.value = 0;
    start();
  },
);

// The first slide is rendered on the server; timers and browser APIs only
// start after hydration and are disposed when navigating away.
onMounted(() => {
  mounted = true;
  motionQuery = window.matchMedia('(prefers-reduced-motion: reduce)');
  updateMotion();
  updateVisibility();
  motionQuery.addEventListener('change', updateMotion);
  document.addEventListener('visibilitychange', updateVisibility);
  start();
});

onUnmounted(() => {
  mounted = false;
  stop();
  motionQuery?.removeEventListener('change', updateMotion);
  document.removeEventListener('visibilitychange', updateVisibility);
});
</script>

<template>
  <section
    v-if="items.length > 0"
    class="relative overflow-hidden rounded-md bg-slate-200"
    aria-label="焦点图轮播"
    aria-roledescription="轮播"
    @mouseenter="hovered = true"
    @mouseleave="hovered = false"
    @focusin="focused = true"
    @focusout="onFocusOut"
    @keydown.left.prevent="go(active - 1)"
    @keydown.right.prevent="go(active + 1)"
  >
    <div class="relative aspect-[16/8]" :aria-live="canPlay ? 'off' : 'polite'">
      <Transition v-for="(item, index) in items" :key="item.id" name="carousel">
        <NuxtLink
          v-show="index === active"
          :to="item.url ?? '/'"
          :target="item.targetBlank ? '_blank' : undefined"
          :tabindex="index === active ? undefined : -1"
          :aria-hidden="index !== active"
          class="absolute inset-0 block focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-white"
        >
          <img
            v-if="item.image"
            :src="item.image"
            :alt="item.title ?? ''"
            :fetchpriority="index === 0 ? 'high' : undefined"
            :loading="index === 0 ? 'eager' : 'lazy'"
            class="h-full w-full object-cover"
          />
          <div class="absolute inset-x-0 bottom-0 bg-linear-to-t from-black/85 to-transparent px-4 pb-10 pt-6 text-white sm:py-3 sm:pr-40">
            <p class="line-clamp-2 text-sm sm:text-base">{{ item.title ?? '无标题' }}</p>
            <p v-if="item.subtitle" class="truncate text-sm text-white/80">{{ item.subtitle }}</p>
          </div>
        </NuxtLink>
      </Transition>
    </div>

    <template v-if="items.length > 1">
      <div class="absolute right-2 bottom-2 z-10 flex items-center">
        <button
          v-for="(_, index) in items"
          :key="index"
          type="button"
          class="inline-flex size-6 items-center justify-center rounded-full focus-visible:outline-2 focus-visible:outline-white"
          :aria-label="`第 ${index + 1} 张`"
          :aria-current="index === active ? 'true' : undefined"
          @click="go(index)"
        >
          <span class="block size-2 rounded-full transition-colors" :class="index === active ? 'bg-white' : 'bg-white/40'" />
        </button>
        <button
          v-if="!reducedMotion"
          type="button"
          class="ml-1 inline-flex size-6 items-center justify-center rounded-full bg-black/30 text-white hover:bg-black/50 focus-visible:outline-2 focus-visible:outline-white"
          :aria-label="paused ? '播放轮播' : '暂停轮播'"
          @click="paused = !paused"
        >
          <svg viewBox="0 0 24 24" fill="currentColor" aria-hidden="true" class="size-3">
            <path :d="paused ? 'M8 5v14l11-7z' : 'M6 5h4v14H6zm8 0h4v14h-4z'" />
          </svg>
        </button>
      </div>
      <button
        type="button"
        class="absolute top-1/2 left-2 flex size-10 -translate-y-1/2 items-center justify-center rounded-full bg-black/30 text-white hover:bg-black/50 focus-visible:outline-2 focus-visible:outline-white"
        aria-label="上一张"
        @click="go(active - 1)"
      >
        <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true" class="size-6"><path d="m15 6-6 6 6 6" /></svg>
      </button>
      <button
        type="button"
        class="absolute top-1/2 right-2 flex size-10 -translate-y-1/2 items-center justify-center rounded-full bg-black/30 text-white hover:bg-black/50 focus-visible:outline-2 focus-visible:outline-white"
        aria-label="下一张"
        @click="go(active + 1)"
      >
        <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true" class="size-6"><path d="m9 6 6 6-6 6" /></svg>
      </button>
    </template>
  </section>
</template>

<style scoped>
.carousel-enter-active,
.carousel-leave-active {
  transition: opacity 0.5s ease;
}
.carousel-enter-from,
.carousel-leave-to {
  opacity: 0;
}
@media (prefers-reduced-motion: reduce) {
  .carousel-enter-active,
  .carousel-leave-active {
    transition: none;
  }
}
</style>
