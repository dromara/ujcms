<script setup lang="ts">
import { computed, ref, toRefs, watch } from 'vue';
import { useI18n } from 'vue-i18n';
import dayjs from 'dayjs';
import { summariseUserAgent } from '@/utils/userAgent';
import { queryOwnSessions, endOwnSession, endOtherSessions } from '@/api/personal';

defineOptions({
  name: 'LoginSessionDialog',
});
const props = defineProps({ modelValue: { type: Boolean, required: true } });
defineEmits({ 'update:modelValue': null });

const { t } = useI18n();
const { modelValue: visible } = toRefs(props);
const loading = ref<boolean>(false);
const currentId = ref<string>();
const sessions = ref<any[]>([]);
const hasOthers = computed(() => sessions.value.some((row) => row.id !== currentId.value));

const fetchSessions = async () => {
  loading.value = true;
  try {
    const result = await queryOwnSessions();
    currentId.value = result.currentId;
    // 当前登录排在最前，其余按登录时间从近到远
    sessions.value = [...result.sessions].sort((a, b) => {
      if (a.id === result.currentId) return -1;
      if (b.id === result.currentId) return 1;
      return dayjs(b.created).valueOf() - dayjs(a.created).valueOf();
    });
  } finally {
    loading.value = false;
  }
};
// 每次打开都重新取：别处的登录随时可能结束或新增
watch(visible, () => {
  if (visible.value) {
    fetchSessions();
  }
});

const handleEnd = async (id: string) => {
  await endOwnSession(id);
  ElMessage.success(t('success'));
  fetchSessions();
};
const handleEndOthers = async () => {
  await endOtherSessions();
  ElMessage.success(t('success'));
  fetchSessions();
};
const formatTime = (value?: string) => (value ? dayjs(value).format('YYYY-MM-DD HH:mm') : '');
</script>

<template>
  <el-dialog :title="$t('menu.personal.loginSession')" :model-value="modelValue" :width="860" top="8vh" @update:model-value="(event) => $emit('update:modelValue', event)">
    <el-alert :title="$t('loginSession.own.intro')" type="info" :closable="false" show-icon class="mb-3" />
    <el-table v-loading="loading" :data="sessions" max-height="50vh">
      <el-table-column :label="$t('loginSession.type')" width="150">
        <template #default="{ row }">
          <el-tag :type="row.type === 1 ? 'primary' : 'info'" size="small" disable-transitions>{{ $t(`loginSession.type.${row.type}`) }}</el-tag>
          <el-tag v-if="row.id === currentId" type="success" size="small" class="ml-1" disable-transitions>{{ $t('loginSession.current') }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column :label="$t('loginSession.userAgent')" min-width="160">
        <template #default="{ row }">
          <el-tooltip :content="row.userAgent" :disabled="!row.userAgent" placement="top">
            <span class="block truncate">{{ summariseUserAgent(row.userAgent) }}</span>
          </el-tooltip>
        </template>
      </el-table-column>
      <el-table-column :label="$t('loginSession.created')" width="150">
        <template #default="{ row }">{{ formatTime(row.created) }}</template>
      </el-table-column>
      <el-table-column :label="$t('loginSession.lastAccess')" width="150">
        <template #default="{ row }">{{ formatTime(row.lastAccess) }}</template>
      </el-table-column>
      <el-table-column property="lastIp" :label="$t('loginSession.lastIp')" min-width="120" show-overflow-tooltip></el-table-column>
      <el-table-column :label="$t('table.action')" width="70">
        <template #default="{ row }">
          <el-popconfirm v-if="row.id !== currentId" :title="$t('loginSession.own.end.confirm')" :width="200" @confirm="() => handleEnd(row.id)">
            <template #reference>
              <el-button type="primary" size="small" link>{{ $t('loginSession.own.end') }}</el-button>
            </template>
          </el-popconfirm>
        </template>
      </el-table-column>
    </el-table>
    <template #footer>
      <el-popconfirm :title="$t('loginSession.own.endOthers.confirm')" :width="260" @confirm="() => handleEndOthers()">
        <template #reference>
          <el-button :disabled="!hasOthers">{{ $t('loginSession.own.endOthers') }}</el-button>
        </template>
      </el-popconfirm>
    </template>
  </el-dialog>
</template>
