<script setup lang="ts">
interface Answer {
  captcha: string;
  captchaToken: string;
}
interface Captcha {
  answer: () => Promise<Answer>;
  refresh: () => void;
  destroy: () => void;
}
const props = defineProps<{ scope?: string }>();
const root = ref<HTMLElement>();
let instance: Captcha | undefined;
let loading: Promise<void> | undefined;

async function answer() {
  if (!root.value) throw new Error('验证组件未就绪，请稍后重试。');
  const target = window as typeof window & { UjcmsCaptcha?: { mount: (element: HTMLElement, options: Record<string, unknown>) => Captcha } };
  if (!target.UjcmsCaptcha) {
    loading ??= new Promise<void>((resolve, reject) => {
      const script = document.createElement('script');
      script.src = '/static/captcha.js';
      script.dataset.lang = 'zh';
      script.onload = () => resolve();
      script.onerror = () => {
        script.remove();
        loading = undefined;
        reject(new Error('人机验证加载失败，请重试。'));
      };
      document.head.append(script);
    });
    await loading;
  }
  if (!target.UjcmsCaptcha) throw new Error('人机验证加载失败，请重试。');
  instance ??= target.UjcmsCaptcha.mount(root.value, { api: '/api', scope: props.scope, popup: true });
  return instance.answer();
}

onBeforeUnmount(() => instance?.destroy());
defineExpose({ answer, refresh: () => instance?.refresh() });
</script>

<template><div ref="root" data-captcha /></template>
