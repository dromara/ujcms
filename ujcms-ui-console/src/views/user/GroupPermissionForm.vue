<script setup lang="ts">
import { ref, watch, computed, onMounted, toRefs } from 'vue';
import { useI18n } from 'vue-i18n';
import { toTree } from '@/utils/tree';
import { currentUser } from '@/stores/useCurrentUser';
import { queryGroup, updateGroupPermission, groupAccessPermissions } from '@/api/user';
import { queryChannelList } from '@/api/content';
import LabelTip from '@/components/LabelTip.vue';
import { loadOrClose } from '@/utils/common';

defineOptions({
  name: 'GroupPermissionForm',
});
const props = defineProps({ modelValue: { type: Boolean, required: true }, beanId: { type: String, default: null } });
const emit = defineEmits({ 'update:modelValue': null, finished: null });

const { beanId, modelValue: visible } = toRefs(props);
const { t } = useI18n();
const form = ref<any>();
const bean = ref<any>({});
const values = ref<any>({});
const buttonLoading = ref<boolean>(false);

const accessPermissionExpand = ref<boolean>(true);
const accessPermissionCheck = ref<boolean>(false);
const accessPermissionTree = ref<any>();
const channelData = ref<any[]>([]);

const disabled = computed(() => currentUser.rank > bean.value.rank);
const fetchGroup = async () => {
  if (beanId?.value != null) {
    bean.value = await loadOrClose(() => queryGroup(beanId.value), () => emit('update:modelValue', false));
    values.value = { ...bean.value };
  }
};
const fetchChannelData = async () => {
  channelData.value = toTree(await queryChannelList());
};
// 已保存的勾选放进 values.accessPermissions：保存时没碰过栏目树（或树隐藏着）也按它提交，不会清空本站原有的浏览权限
const applyAccessPermissions = () => {
  const tree = accessPermissionTree.value;
  if (tree == null) return;
  tree.setCheckedKeys([]);
  (values.value.accessPermissions ?? []).forEach((key: string) => {
    tree.setChecked(key, true, false);
  });
};
const fetchAccessPermissions = async () => {
  if (beanId?.value != null) {
    values.value.accessPermissions = await groupAccessPermissions(beanId.value);
    applyAccessPermissions();
  }
};

watch(visible, async () => {
  if (visible.value) {
    // 先取用户组再取勾选：用户组详情里的 accessPermissions 总是空的，后到会把取回的勾选覆盖掉
    await fetchGroup();
    await fetchAccessPermissions();
  }
});
// 关闭“全部浏览权限”后栏目树重新出现，按当前的勾选还原
watch(accessPermissionTree, (tree) => {
  if (tree != null) applyAccessPermissions();
});
onMounted(() => {
  fetchChannelData();
});

const expandTree = (checked: boolean, tree: any, data: any[], key?: string) => {
  data.forEach((item) => {
    if (item.children) {
      tree.getNode(item[key ?? 'key']).expanded = checked;
      expandTree(checked, tree, item.children, key);
    }
  });
};
const checkTree = (checked: boolean, tree: any, data: any[], key?: string) => {
  tree.setCheckedKeys(checked ? data.map((item: any) => item[key ?? 'key']) : []);
};

const handleSubmit = () => {
  form.value.validate(async (valid: boolean) => {
    if (!valid) return;
    // 栏目树显示着时以树上的勾选为准（还原勾选用的 setChecked 不触发 @check）；树隐藏时提交取回的勾选
    handleAccessPermission();
    buttonLoading.value = true;
    try {
      await updateGroupPermission(values.value);
      emit('finished');
      emit('update:modelValue', false);
      ElMessage.success(t('success'));
    } finally {
      buttonLoading.value = false;
    }
  });
};
const handleAccessPermission = () => {
  if (accessPermissionTree.value != null) {
    values.value.accessPermissions = [...accessPermissionTree.value.getCheckedNodes(), ...accessPermissionTree.value.getHalfCheckedNodes()].map((item) => item.id);
  }
};
</script>

<template>
  <el-drawer :title="$t('permissionSettings')" :model-value="modelValue" :size="414" @update:model-value="(event) => $emit('update:modelValue', event)">
    <template #default>
      <el-form ref="form" :model="values" :disabled="disabled" label-width="150px">
        <el-form-item prop="allAccessPermission">
          <template #label><label-tip message="group.allAccessPermission" help /></template>
          <el-switch v-model="values.allAccessPermission"></el-switch>
        </el-form-item>
        <template v-if="!values.allAccessPermission">
          <div class="border-t">
            <el-checkbox v-model="accessPermissionExpand" :label="$t('expand/collapse')" @change="(checked: any) => expandTree(checked, accessPermissionTree, channelData, 'id')" />
            <el-checkbox
              v-model="accessPermissionCheck"
              :label="$t('checkAll/uncheckAll')"
              @change="
                (checked: any) => {
                  checkTree(checked, accessPermissionTree, channelData, 'id');
                  handleAccessPermission();
                }
              "
            />
          </div>
          <el-tree
            ref="accessPermissionTree"
            :data="channelData"
            node-key="id"
            :props="{ label: 'name' }"
            class="border rounded"
            default-expand-all
            show-checkbox
            @check="() => handleAccessPermission()"
          />
        </template>
      </el-form>
    </template>
    <template #footer>
      <div class="flex items-center justify-between">
        <div>
          <el-tag>{{ values?.name }}</el-tag>
        </div>
        <div>
          <el-button @click="() => $emit('update:modelValue', false)">{{ $t('cancel') }}</el-button>
          <el-button type="primary" :loading="buttonLoading" :disabled="disabled" @click="() => handleSubmit()">{{ $t('save') }}</el-button>
        </div>
      </div>
    </template>
  </el-drawer>
</template>
