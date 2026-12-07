<script setup lang="ts">
import { onMounted, ref } from 'vue';
import { SwitchButton } from '@element-plus/icons-vue';
import { useI18n } from 'vue-i18n';
import dayjs from 'dayjs';
import { perm } from '@/stores/useCurrentUser';
import { pageSizes, pageLayout, toParams, resetParams } from '@/utils/common';
import { summariseUserAgent } from '@/utils/userAgent';
import { queryLoginSessionPage, deleteLoginSession } from '@/api/user';
import { queryOwnSessions } from '@/api/personal';
import { ColumnList, ColumnSetting } from '@/components/TableList';
import { QueryForm, QueryItem } from '@/components/QueryForm';

defineOptions({
  name: 'LoginSessionList',
});
const { t } = useI18n();
const params = ref<any>({});
const sort = ref<any>();
const currentPage = ref<number>(1);
const pageSize = ref<number>(10);
const total = ref<number>(0);
const table = ref<any>();
const data = ref<any[]>([]);
const selection = ref<any[]>([]);
const loading = ref<boolean>(false);
// 这个页面自己所用的登录：在列表里标出来，免得把自己踢下线
const currentId = ref<string>();
const fetchData = async () => {
  loading.value = true;
  try {
    const {
      content,
      page: { totalElements },
    } = await queryLoginSessionPage({ ...toParams(params.value), Q_OrderBy: sort.value, page: currentPage.value, pageSize: pageSize.value });
    data.value = content;
    total.value = Number(totalElements);
  } finally {
    loading.value = false;
  }
};
onMounted(async () => {
  fetchData();
  currentId.value = (await queryOwnSessions()).currentId;
});

const handleSort = ({ column, prop, order }: { column: any; prop: string | null; order: string | null }) => {
  if (prop && order) {
    sort.value = (column.sortBy ?? prop) + (order === 'descending' ? '_desc' : '');
  } else {
    sort.value = undefined;
  }
  fetchData();
};
const handleSearch = () => fetchData();
const handleReset = () => {
  table.value.clearSort();
  resetParams(params.value);
  sort.value = undefined;
  fetchData();
};
const handleEnd = async (ids: string[]) => {
  await deleteLoginSession(ids);
  fetchData();
  ElMessage.success(t('success'));
};
// 精确到分钟：看的是“什么时候登录的、多久没动了”，秒没有用处，省下的宽度留给设备一列
const formatTime = (value?: string) => (value ? dayjs(value).format('YYYY-MM-DD HH:mm') : '');
// 登录方式：口令、口令加短信是固定的两种，其余是外部登录（统一身份认证）的名称，原样显示
const methodLabel = (method?: string) => (method === 'password' || method === 'sms' || method === 'totp' ? t(`loginSession.method.${method}`) : (method ?? ''));
</script>

<template>
  <div>
    <div class="mb-3">
      <query-form :params="params" @search="handleSearch" @reset="handleReset">
        <query-item :label="$t('loginSession.user')" name="Q_Contains_user-username"></query-item>
        <query-item :label="$t('loginSession.type')" name="Q_In_type_Int" :options="[1, 2].map((item) => ({ label: $t(`loginSession.type.${item}`), value: item }))"></query-item>
        <query-item :label="$t('loginSession.ip')" name="Q_Contains_ip"></query-item>
        <query-item :label="$t('loginSession.lastIp')" name="Q_Contains_lastIp"></query-item>
        <query-item :label="$t('loginSession.created')" name="Q_GE_created_DateTime,Q_LE_created_DateTime" type="datetime"></query-item>
        <query-item label="ID" name="Q_EQ_id_Long" type="id"></query-item>
      </query-form>
    </div>
    <div>
      <el-popconfirm :title="$t('loginSession.op.end.confirm')" :width="260" @confirm="() => handleEnd(selection.map((row) => row.id))">
        <template #reference>
          <el-button :disabled="selection.length <= 0 || perm('loginSession:delete')" :icon="SwitchButton">{{ $t('loginSession.op.end') }}</el-button>
        </template>
      </el-popconfirm>
      <column-setting name="loginSession" class="ml-2" />
    </div>
    <div class="mt-3 app-block">
      <el-table ref="table" v-loading="loading" :data="data" @selection-change="(rows) => (selection = rows)" @sort-change="handleSort">
        <column-list name="loginSession">
          <!-- 自己正在用的登录不能勾选：在这里结束它等于把自己踢下线，退出请走账号菜单 -->
          <el-table-column type="selection" width="38" :selectable="(row: any) => row.id !== currentId"></el-table-column>
          <el-table-column property="id" label="ID" width="200" sortable="custom" display="none"></el-table-column>
          <el-table-column property="user.username" :label="$t('loginSession.user')" sort-by="user-username" sortable="custom" min-width="150">
            <template #default="{ row }">
              <!-- 一行排下：用户名过长时截断，“当前登录”的标记不换行、不被挤掉 -->
              <span class="flex items-center">
                <span class="truncate" :title="row.user?.username">{{ row.user?.username }}</span>
                <el-tag v-if="row.id === currentId" type="success" size="small" class="ml-1 shrink-0" disable-transitions>{{ $t('loginSession.current') }}</el-tag>
              </span>
            </template>
          </el-table-column>
          <el-table-column property="type" :label="$t('loginSession.type')" sortable="custom" width="80">
            <template #default="{ row }">
              <el-tag :type="row.type === 1 ? 'primary' : 'info'" size="small" disable-transitions>{{ $t(`loginSession.type.${row.type}`) }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column property="method" :label="$t('loginSession.method')" sortable="custom" width="110" show-overflow-tooltip>
            <template #default="{ row }">{{ methodLabel(row.method) }}</template>
          </el-table-column>
          <el-table-column property="created" :label="$t('loginSession.created')" sortable="custom" width="150">
            <template #default="{ row }">{{ formatTime(row.created) }}</template>
          </el-table-column>
          <el-table-column property="lastAccess" :label="$t('loginSession.lastAccess')" sortable="custom" width="150">
            <template #default="{ row }">{{ formatTime(row.lastAccess) }}</template>
          </el-table-column>
          <el-table-column property="expires" :label="$t('loginSession.expires')" sortable="custom" width="150" display="none">
            <template #default="{ row }">{{ formatTime(row.expires) }}</template>
          </el-table-column>
          <!-- 默认只显示最近IP：应用登录（手机网络）的地址常变，“现在在哪里”看的是最近一次；登录IP在列设置里可以打开 -->
          <el-table-column property="ip" :label="$t('loginSession.ip')" sortable="custom" min-width="120" show-overflow-tooltip display="none"></el-table-column>
          <el-table-column property="lastIp" :label="$t('loginSession.lastIp')" sortable="custom" min-width="120" show-overflow-tooltip></el-table-column>
          <el-table-column property="userAgent" :label="$t('loginSession.userAgent')" min-width="150">
            <template #default="{ row }">
              <el-tooltip :content="row.userAgent" :disabled="!row.userAgent" placement="top">
                <span class="block truncate">{{ summariseUserAgent(row.userAgent) }}</span>
              </el-tooltip>
            </template>
          </el-table-column>
          <el-table-column :label="$t('table.action')" width="90">
            <template #default="{ row }">
              <el-popconfirm :title="$t('loginSession.op.end.confirm')" :width="260" @confirm="() => handleEnd([row.id])">
                <template #reference>
                  <el-button type="primary" :disabled="row.id === currentId || perm('loginSession:delete')" size="small" link>{{ $t('loginSession.op.end') }}</el-button>
                </template>
              </el-popconfirm>
            </template>
          </el-table-column>
        </column-list>
      </el-table>
      <el-pagination
        v-model:current-page="currentPage"
        v-model:page-size="pageSize"
        :total="total"
        :page-sizes="pageSizes"
        :layout="pageLayout"
        size="small"
        background
        class="justify-end px-3 py-2"
        @size-change="() => fetchData()"
        @current-change="() => fetchData()"
      ></el-pagination>
    </div>
  </div>
</template>
