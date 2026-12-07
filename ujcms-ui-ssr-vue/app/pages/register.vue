<script setup lang="ts">
import { apiFetch } from '~/api/http';
import { encryptPassword, errorMessage, memberRequest } from '~/api/member';

useSeoMeta({ title: '注册' });
const route = useRoute();
const ready = ref(false);
onMounted(() => {
  ready.value = true;
});
const { session } = useSessionState();
const config = computed(() => session.value.config?.register);
const security = computed(() => session.value.config?.security);
const verifyMode = computed(() => Number(config.value?.verifyMode ?? 1));
const username = ref('');
const password = ref('');
const confirm = ref('');
const receiver = ref('');
const messageId = ref('');
const code = ref('');
const error = ref('');
const notice = ref('');
const completed = ref(false);
const submitting = ref(false);
const sending = ref(false);
const cooldown = ref(0);
const captcha = useTemplateRef('captcha');
let timer: ReturnType<typeof setInterval> | undefined;
onBeforeUnmount(() => clearInterval(timer));
watch(receiver, () => {
  messageId.value = '';
  code.value = '';
});

async function sendCode() {
  if (sending.value || cooldown.value) return;
  error.value = '';
  if (!(verifyMode.value === 3 ? /^[^@\s]+@[^@\s]+\.[^@\s]+$/ : /^1\d{10}$/).test(receiver.value)) {
    error.value = verifyMode.value === 3 ? '请填写有效的邮箱地址。' : '请填写有效的手机号码。';
    return;
  }
  sending.value = true;
  const destination = receiver.value;
  try {
    const answer = await captcha.value!.answer();
    const response = await memberRequest<{ shortMessageId: string }>(`sms/${verifyMode.value === 3 ? 'email' : 'mobile'}`, { ...answer, receiver: destination, usage: 1 });
    if (receiver.value === destination) messageId.value = response.result!.shortMessageId;
    cooldown.value = 90;
    clearInterval(timer);
    timer = setInterval(() => {
      if (--cooldown.value <= 0) clearInterval(timer);
    }, 1000);
    notice.value = '验证码已发送，请查收。';
  } catch (e) {
    error.value = errorMessage(e);
  } finally {
    captcha.value?.refresh();
    sending.value = false;
  }
}

async function submit() {
  if (submitting.value || sending.value || completed.value) return;
  error.value = '';
  notice.value = '';
  if (password.value !== confirm.value) {
    error.value = '两次输入的密码不一致。';
    return;
  }
  submitting.value = true;
  try {
    const available = await apiFetch<boolean>('/api/user/username-not-exist', { searchParams: { username: username.value } });
    if (!available) throw new Error('用户名已存在，请更换用户名。');
    const body: Record<string, unknown> = { username: username.value, password: await encryptPassword(password.value) };
    if ([1, 2].includes(verifyMode.value)) Object.assign(body, await captcha.value!.answer());
    else {
      if (!messageId.value) throw new Error('请先获取验证码。');
      const kind = verifyMode.value === 3 ? 'email' : 'mobile';
      Object.assign(body, { [kind]: receiver.value, [`${kind}MessageId`]: messageId.value, [`${kind}MessageValue`]: code.value });
    }
    const response = await memberRequest('register', body);
    password.value = '';
    confirm.value = '';
    completed.value = true;
    if (response.status === 100) {
      notice.value = response.message || '注册成功，等待管理员审核。';
      return;
    }
    await navigateTo({ path: '/login', query: { registered: '1', username: username.value, returnTo: safeReturnTo(route.query.returnTo) } });
  } catch (e) {
    error.value = errorMessage(e);
    captcha.value?.refresh();
  } finally {
    submitting.value = false;
  }
}
</script>

<template>
  <AuthShell title="注册账号" intro="创建账号，与我们交流您的问题和建议。" tab="register">
    <p v-if="!config" role="alert" class="form-error">暂时无法加载注册设置，请刷新后重试。</p>
    <p v-else-if="!config.enabled" role="status" class="py-8 text-center text-cms-content-muted">注册暂时关闭，请稍后再试。</p>
    <p v-else-if="completed" role="status" class="form-success">{{ notice }}</p>
    <form v-else class="space-y-5" @submit.prevent="submit">
      <fieldset :disabled="!ready" class="space-y-5">
        <p v-if="error" role="alert" class="form-error">{{ error }}</p>
        <p v-if="notice" role="status" class="form-success">{{ notice }}</p>
        <label class="form-label"
          >用户名
          <input
            v-model.trim="username"
            class="form-input"
            required
            autocomplete="username"
            :minlength="Number(config.usernameMinLength ?? 4)"
            :maxlength="Number(config.usernameMaxLength ?? 20)"
            :pattern="String(config.usernameRegex ?? '.*')"
            aria-describedby="username-help"
          />
        </label>
        <p id="username-help" class="text-xs text-cms-content-muted">
          {{ config.usernameMinLength }}–{{ config.usernameMaxLength }} 个字符，可使用字母、数字、汉字、点、横线或下划线。
        </p>
        <label class="form-label"
          >密码
          <input
            v-model="password"
            class="form-input"
            type="password"
            required
            autocomplete="new-password"
            :minlength="Number(security?.passwordMinLength ?? 0)"
            :maxlength="Number(security?.passwordMaxLength ?? 64)"
            :pattern="String(security?.passwordPattern ?? '.*')"
          />
        </label>
        <label class="form-label">确认密码<input v-model="confirm" class="form-input" type="password" required autocomplete="new-password" /></label>
        <template v-if="verifyMode === 3 || verifyMode === 4">
          <label class="form-label"
            >{{ verifyMode === 3 ? '电子邮箱' : '手机号码' }}
            <input
              v-model.trim="receiver"
              class="form-input"
              :type="verifyMode === 3 ? 'email' : 'tel'"
              :autocomplete="verifyMode === 3 ? 'email' : 'tel'"
              required
              :readonly="sending"
            />
          </label>
          <label class="form-label">验证码<input v-model="code" class="form-input" required autocomplete="one-time-code" /></label>
          <button type="button" class="text-sm text-cms-primary disabled:text-slate-400" :disabled="sending || cooldown > 0 || submitting" @click="sendCode">
            {{ cooldown ? `${cooldown} 秒后重新发送` : sending ? '发送中…' : '获取验证码' }}
          </button>
        </template>
        <CaptchaField ref="captcha" />
        <button type="submit" class="form-button w-full" :disabled="submitting || sending">{{ submitting ? '注册中…' : '注册' }}</button>
      </fieldset>
    </form>
  </AuthShell>
</template>
