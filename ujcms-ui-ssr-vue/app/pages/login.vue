<script setup lang="ts">
import { apiFetch } from '~/api/http';
import { encryptPassword, errorMessage, memberRequest } from '~/api/member';

useSeoMeta({ title: '登录' });
const route = useRoute();
const ready = ref(false);
onMounted(() => {
  ready.value = true;
});
const { session } = useSessionState();
const { user, refreshUser } = useMember();
const returnTo = computed(() => safeReturnTo(route.query.returnTo));
const username = ref(pickQueryString(route.query.username));
const password = ref('');
const showPassword = ref(false);
const submitting = ref(false);
const sending = ref(false);
const error = ref('');
const notice = ref(route.query.registered === '1' ? '注册成功，请登录。' : '');
const captcha = useTemplateRef('captcha');
// Second factor asked for after a correct password. Only accounts that can enter the console get one; `method` says
// which: `sms` (a code sent to the mobile on file) or `totp` (the code an authenticator app shows — nothing to send).
const challenge = ref<{ mfaToken: string; maskedMobile?: string; method?: string }>();
const isTotp = computed(() => challenge.value?.method === 'totp');
const shortMessageId = ref('');
const code = ref('');
const cooldown = ref(0);
let timer: ReturnType<typeof setInterval> | undefined;
onBeforeUnmount(() => clearInterval(timer));
const changePassword = ref(false);
const newPassword = ref('');
const confirmPassword = ref('');
const security = computed(() => session.value.config?.security);

async function sendCode() {
  if (!challenge.value || sending.value || cooldown.value) return;
  sending.value = true;
  error.value = '';
  try {
    const response = await memberRequest<{ shortMessageId: string; cooldownSeconds?: number }>('mfa/send', { mfaToken: challenge.value.mfaToken });
    if (response.status === 1021) {
      challenge.value = undefined;
      throw new Error(response.message || '验证已过期，请重新登录。');
    }
    shortMessageId.value = response.result!.shortMessageId;
    cooldown.value = response.result?.cooldownSeconds ?? 90;
    clearInterval(timer);
    timer = setInterval(() => {
      if (--cooldown.value <= 0) clearInterval(timer);
    }, 1000);
    notice.value = '验证码已发送。';
  } catch (e) {
    error.value = errorMessage(e);
  } finally {
    sending.value = false;
  }
}

async function submit() {
  if (submitting.value) return;
  error.value = '';
  notice.value = '';
  submitting.value = true;
  try {
    if (changePassword.value) {
      if (newPassword.value !== confirmPassword.value) throw new Error('两次输入的密码不一致。');
      // The login that asked for the change has already checked the old password; the gateway holds the change
      // token it was given, so only the new password travels.
      await memberRequest('password', { newPassword: await encryptPassword(newPassword.value) }, 'PUT');
      password.value = '';
      newPassword.value = '';
      confirmPassword.value = '';
      changePassword.value = false;
      notice.value = '密码已修改，请使用新密码登录。';
      return;
    }
    let response;
    if (challenge.value) {
      response = await memberRequest('mfa/verify', {
        mfaToken: challenge.value.mfaToken,
        code: code.value,
        ...(isTotp.value ? {} : { shortMessageId: shortMessageId.value }),
      });
    } else {
      const required = await apiFetch<boolean>('/api/captcha/is-display');
      const answer = required ? await captcha.value!.answer() : {};
      response = await memberRequest<{ mfaToken: string; maskedMobile?: string; method?: string }>('login', {
        username: username.value,
        password: await encryptPassword(password.value),
        ...answer,
      });
      if (response.status === 1020) {
        challenge.value = response.result;
        password.value = '';
        code.value = '';
        notice.value = response.result?.method === 'totp' ? '请输入动态口令。' : response.message || '请完成短信验证。';
        return;
      }
    }
    // Also after a second-factor check: the password was right, but must be changed before the login completes.
    if ([1010, 1011].includes(response.status)) {
      challenge.value = undefined;
      changePassword.value = true;
      password.value = '';
      notice.value = response.message || '请先修改密码。';
      return;
    }
    if (response.status !== 0) {
      if (response.status === 1021) challenge.value = undefined;
      throw new Error(response.message || '登录失败，请重试。');
    }
    password.value = '';
    await refreshUser();
    await navigateTo(returnTo.value);
  } catch (e) {
    error.value = errorMessage(e);
    captcha.value?.refresh();
  } finally {
    submitting.value = false;
  }
}
</script>

<template>
  <AuthShell title="欢迎回来" intro="登录账号后，即可提交留言。" tab="login">
    <div v-if="user" class="space-y-4">
      <p role="status">您已登录：{{ user.nickname || user.username }}</p>
      <NuxtLink :to="returnTo" class="form-button">继续访问</NuxtLink>
    </div>
    <form v-else class="space-y-5" @submit.prevent="submit">
      <fieldset :disabled="!ready" class="space-y-5">
        <p v-if="error" role="alert" class="form-error">{{ error }}</p>
        <p v-if="notice" role="status" class="form-success">{{ notice }}</p>
        <template v-if="challenge && isTotp">
          <p class="text-sm text-cms-content-muted">请打开手机上的验证器 App，输入当前显示的 6 位动态口令。</p>
          <label class="form-label"
            >动态口令
            <input v-model="code" class="form-input" required autocomplete="one-time-code" inputmode="numeric" maxlength="7" />
          </label>
        </template>
        <template v-else-if="challenge">
          <p class="text-sm text-cms-content-muted">验证码将发送至 {{ challenge.maskedMobile }}</p>
          <label class="form-label"
            >短信验证码
            <input v-model="code" class="form-input" required autocomplete="one-time-code" inputmode="numeric" />
          </label>
          <button type="button" :disabled="sending || cooldown > 0" class="text-sm text-cms-primary disabled:text-slate-400" @click="sendCode">
            {{ cooldown ? `${cooldown} 秒后重新发送` : sending ? '发送中…' : '发送验证码' }}
          </button>
        </template>
        <template v-else>
          <label class="form-label">用户名<input v-model.trim="username" class="form-input" required autocomplete="username" :readonly="changePassword" /></label>
          <template v-if="!changePassword">
            <label class="form-label"
              >密码
              <input v-model="password" class="form-input" :type="showPassword ? 'text' : 'password'" required autocomplete="current-password" />
            </label>
            <label class="flex items-center gap-2 text-sm text-cms-content-muted"><input v-model="showPassword" type="checkbox" />显示密码</label>
          </template>
          <template v-else>
            <label class="form-label"
              >新密码<input
                v-model="newPassword"
                class="form-input"
                type="password"
                required
                autocomplete="new-password"
                :minlength="Number(security?.passwordMinLength ?? 0)"
                :maxlength="Number(security?.passwordMaxLength ?? 64)"
                :pattern="String(security?.passwordPattern ?? '.*')"
            /></label>
            <label class="form-label">确认新密码<input v-model="confirmPassword" class="form-input" type="password" required autocomplete="new-password" /></label>
          </template>
        </template>
        <CaptchaField ref="captcha" />
        <button type="submit" class="form-button w-full" :disabled="submitting || (!!challenge && !isTotp && !shortMessageId)">
          {{ submitting ? '处理中…' : changePassword ? '修改密码' : challenge ? '验证并登录' : '登录' }}
        </button>
        <button
          v-if="challenge"
          type="button"
          class="text-sm text-cms-primary"
          @click="
            challenge = undefined;
            shortMessageId = '';
            code = '';
            notice = '';
          "
        >
          返回账号登录
        </button>
      </fieldset>
    </form>
  </AuthShell>
</template>
