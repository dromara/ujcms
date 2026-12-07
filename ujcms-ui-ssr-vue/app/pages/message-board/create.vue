<script setup lang="ts">
import { fetchMessageTypes } from '~/api/message-board';
import { errorMessage, memberRequest } from '~/api/member';

definePageMeta({ alias: ['/message-board/form'] });
useSeoMeta({ title: '我要留言' });
const ready = ref(false);
onMounted(() => {
  ready.value = true;
});
const { session } = useSessionState();
const { user } = useMember();
const loginRequired = computed(() => session.value.site?.messageBoard?.loginRequired && !user.value);
const {
  data: types,
  error: typesError,
  refresh,
} = await useAsyncData(
  () => `message-types-${session.value.site?.id}`,
  () => (session.value.site?.messageBoard?.enabled ? fetchMessageTypes(session.value.site.id) : Promise.resolve([])),
  { default: () => [] },
);
const form = reactive({ typeId: types.value[0]?.id ?? '', title: '', text: '', contact: '', phone: '', email: '', open: true, website: '' });
watch(types, (items) => {
  if (!form.typeId) form.typeId = items[0]?.id ?? '';
});
const captcha = useTemplateRef('captcha');
const error = ref('');
const submitting = ref(false);
async function submit() {
  if (submitting.value) return;
  error.value = '';
  if (!form.title.trim() || !form.text.trim()) {
    error.value = '请填写留言标题和内容。';
    return;
  }
  submitting.value = true;
  try {
    const answer = await captcha.value!.answer();
    await memberRequest('message-board', { ...form, siteId: session.value.site!.id, ...answer });
    await navigateTo('/message-board?submitted=1');
  } catch (e) {
    error.value = errorMessage(e);
    captcha.value?.refresh();
  } finally {
    submitting.value = false;
  }
}
</script>

<template>
  <MessageBoardShell title="我要留言" detail>
    <div v-if="loginRequired" class="space-y-4 rounded-lg border border-cms-border p-6">
      <p>请先登录后再提交留言。</p>
      <NuxtLink :to="{ path: '/login', query: { returnTo: '/message-board/create' } }" class="form-button">登录后留言</NuxtLink>
      <NuxtLink :to="{ path: '/register', query: { returnTo: '/message-board/create' } }" class="ml-4 text-cms-primary">注册账号</NuxtLink>
    </div>
    <div v-else-if="typesError" role="alert" class="form-error">留言类别加载失败。<button class="ml-3 underline" @click="refresh()">重试</button></div>
    <p v-else-if="!types.length" role="status" class="text-cms-content-muted">暂无可用的留言类别，请稍后再试。</p>
    <form v-else class="space-y-5 rounded-lg border border-cms-border p-5 sm:p-6" @submit.prevent="submit">
      <fieldset :disabled="!ready" class="space-y-5">
        <p v-if="error" role="alert" class="form-error">{{ error }}</p>
        <fieldset>
          <legend class="form-label mb-2">留言类别 *</legend>
          <div class="flex flex-wrap gap-3">
            <label v-for="type in types" :key="type.id" class="flex items-center gap-2 rounded border border-cms-border px-3 py-2 text-sm"
              ><input v-model="form.typeId" type="radio" name="typeId" :value="type.id" required />{{ type.name }}</label
            >
          </div>
        </fieldset>
        <label class="form-label">留言标题 *<input v-model="form.title" class="form-input" required maxlength="150" /></label>
        <label class="form-label">留言内容 *<textarea v-model="form.text" class="form-input" required maxlength="2000" rows="6" /></label>
        <div class="grid gap-5 sm:grid-cols-2">
          <label class="form-label">联系人<input v-model="form.contact" class="form-input" maxlength="30" autocomplete="name" /></label>
          <label class="form-label">联系电话<input v-model="form.phone" class="form-input" maxlength="50" type="tel" autocomplete="tel" /></label>
        </div>
        <label class="form-label">电子邮箱<input v-model="form.email" class="form-input" maxlength="50" type="email" autocomplete="email" /></label>
        <label class="flex items-center gap-2 text-sm"><input v-model="form.open" type="checkbox" />公开留言内容</label>
        <p class="text-xs text-cms-content-muted">留言审核后展示；联系方式不会公开。</p>
        <CaptchaField ref="captcha" scope="messageBoard" />
        <input v-model="form.website" type="text" name="website" tabindex="-1" autocomplete="off" aria-hidden="true" class="absolute -left-[9999px] size-px opacity-0" />
        <button type="submit" class="form-button w-full sm:w-auto" :disabled="submitting">{{ submitting ? '提交中…' : '确认提交' }}</button>
      </fieldset>
    </form>
  </MessageBoardShell>
</template>
