<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue';
import { ElMessage, ElMessageBox } from 'element-plus';
import { Plus, Refresh, Search, Switch, MapLocation } from '@element-plus/icons-vue';
import PageShell from '@/components/common/PageShell.vue';
import ProductSelect from '@/components/common/ProductSelect.vue';
import {
  deleteInventoryItem,
  getInventoryItems,
  updateInventoryItem
} from '@/api/inventory';
import { createInboundLog, createTransferLog } from '@/api/logs';
import { uploadImage } from '@/api/upload';
import type { InventoryItem, LogsInboundReq, LogsTransferReq } from '@/types/interfaces';
import {
  CATEGORY_OPTIONS,
  SURFACE_OPTIONS,
  WAREHOUSE_OPTIONS,
  formatMoney,
  getOptionLabel,
  getOptionTagType,
  getUnitLabel
} from '@/constants/enums';
import { useUserStore } from '@/stores/user';
import { useInventoryCatalogStore } from '@/stores/inventoryCatalog';
import warehouseMapImg from '@/assets/warehouselist.png';

const userStore = useUserStore();
const catalog = useInventoryCatalogStore();
const isAdmin = computed(() => userStore.isAdmin());

const loading = ref(false);
const rows = ref<InventoryItem[]>([]);
const total = ref(0);
const query = reactive({
  current: 1,
  size: 12,
  category: undefined as number | undefined,
  surface: undefined as number | undefined,
  keyword: ''
});

const filteredRows = computed(() => {
  const kw = query.keyword.trim().toLowerCase();
  if (!kw) return rows.value;
  return rows.value.filter(
    (r) =>
      r.model?.toLowerCase().includes(kw) ||
      r.manufacturer?.toLowerCase().includes(kw) ||
      r.specification?.toLowerCase().includes(kw)
  );
});

const fetchList = async () => {
  loading.value = true;
  try {
    const res: any = await getInventoryItems({
      current: query.current,
      size: query.size,
      category: query.category != null ? String(query.category) : undefined,
      surface: query.surface != null ? String(query.surface) : undefined
    });
    const body = res.data;
    if (body?.code === 200 && body.data) {
      rows.value = body.data.records || [];
      total.value = body.data.total || 0;
    } else {
      rows.value = [];
      total.value = 0;
    }
  } catch (err) {
    console.error('加载库存失败:', err);
    ElMessage.error('加载库存列表失败');
  } finally {
    loading.value = false;
  }
};

const handleSearch = () => {
  query.current = 1;
  fetchList();
};

const handleReset = () => {
  query.category = undefined;
  query.surface = undefined;
  query.keyword = '';
  query.current = 1;
  fetchList();
};

// 仓库分布图预览
const mapVisible = ref(false);

// 编辑抽屉
const editDrawer = ref(false);
const editSubmitting = ref(false);
const uploadLoading = ref(false);
const editForm = reactive<InventoryItem>({
  id: 0,
  model: '',
  manufacturer: '',
  specification: '',
  surface: 1,
  category: 1,
  warehouse_num: 1,
  total_amount: 0,
  unit_per_box: 1,
  selling_price: 0,
  picture: '',
  remark: ''
});

const openEdit = (row: InventoryItem) => {
  Object.assign(editForm, {
    ...row,
    selling_price: row.selling_price ?? 0,
    picture: row.picture ?? '',
    remark: row.remark ?? ''
  });
  editDrawer.value = true;
};

const handleUploadPicture = async (option: any) => {
  if (!editForm.id) return;
  uploadLoading.value = true;
  try {
    const res: any = await uploadImage(option.file, editForm.id);
    if (res.data?.code === 200 && res.data?.data?.url) {
      editForm.picture = res.data.data.url;
      ElMessage.success('图片上传成功');
    } else {
      ElMessage.error(res.data?.message || '上传失败');
    }
  } catch {
    ElMessage.error('图片上传失败');
  } finally {
    uploadLoading.value = false;
  }
};

const submitEdit = async () => {
  editSubmitting.value = true;
  try {
    const res: any = await updateInventoryItem({
      id: editForm.id,
      model: editForm.model,
      manufacturer: editForm.manufacturer,
      specification: editForm.specification,
      surface: editForm.surface,
      category: editForm.category,
      warehouse_num: editForm.warehouse_num,
      total_amount: editForm.total_amount,
      unit_per_box: editForm.unit_per_box,
      selling_price: editForm.selling_price,
      picture: editForm.picture,
      remark: editForm.remark
    });
    if (res.data?.code === 200) {
      ElMessage.success('库存商品已更新');
      editDrawer.value = false;
      fetchList();
      catalog.ensureLoaded(true);
    } else {
      ElMessage.error(res.data?.message || '更新失败');
    }
  } catch {
    ElMessage.error('更新失败，请检查参数');
  } finally {
    editSubmitting.value = false;
  }
};

const handleDelete = (row: InventoryItem) => {
  ElMessageBox.confirm(`确认删除商品「${row.model}」吗？删除后关联分享短链也将失效。`, '删除确认', {
    type: 'warning',
    confirmButtonText: '确认删除',
    cancelButtonText: '取消'
  })
    .then(async () => {
      const res: any = await deleteInventoryItem(row.id);
      if (res.data?.code === 200) {
        ElMessage.success('删除成功');
        fetchList();
        catalog.ensureLoaded(true);
      } else {
        ElMessage.error(res.data?.message || '删除失败');
      }
    })
    .catch(() => {});
};

// 新建入库抽屉
const inboundDrawer = ref(false);
const inboundSubmitting = ref(false);
const inboundForm = reactive<LogsInboundReq>({
  model: '',
  manufacturer: '',
  specification: '',
  warehouse_num: 1,
  selling_price: 0,
  category: 1,
  surface: 1,
  total_amount: 10,
  unit_per_box: 4,
  remark: ''
});

const openInbound = () => {
  Object.assign(inboundForm, {
    model: '',
    manufacturer: '',
    specification: '',
    warehouse_num: 1,
    selling_price: 0,
    category: 1,
    surface: 1,
    total_amount: 10,
    unit_per_box: 4,
    remark: ''
  });
  inboundDrawer.value = true;
};

const submitInbound = async () => {
  if (!inboundForm.model || !inboundForm.manufacturer) {
    ElMessage.warning('请填写型号和厂商');
    return;
  }
  inboundSubmitting.value = true;
  try {
    const res: any = await createInboundLog({ ...inboundForm });
    if (res.data?.code === 200) {
      ElMessage.success('入库提交成功');
      inboundDrawer.value = false;
      fetchList();
      catalog.ensureLoaded(true);
    } else {
      ElMessage.error(res.data?.message || '入库失败');
    }
  } catch {
    ElMessage.error('入库提交失败');
  } finally {
    inboundSubmitting.value = false;
  }
};

// 调库抽屉
const transferDrawer = ref(false);
const transferSubmitting = ref(false);
const transferSelectedItem = ref<InventoryItem | undefined>(undefined);
const transferForm = reactive<LogsTransferReq>({
  item_id: 0,
  log_type: 3,
  source_warehouse: 1,
  target_warehouse: 2,
  remark: ''
});

const openTransfer = (row?: InventoryItem) => {
  catalog.ensureLoaded();
  transferSelectedItem.value = row;
  transferForm.item_id = row?.id || 0;
  transferForm.source_warehouse = row?.warehouse_num || 1;
  transferForm.target_warehouse = row?.warehouse_num === 1 ? 2 : 1;
  transferForm.remark = '';
  transferDrawer.value = true;
};

const handleTransferProductSelect = (item: InventoryItem | undefined) => {
  transferSelectedItem.value = item;
  if (item) {
    transferForm.item_id = item.id;
    transferForm.source_warehouse = item.warehouse_num || 1;
    if (transferForm.target_warehouse === transferForm.source_warehouse) {
      transferForm.target_warehouse = transferForm.source_warehouse === 1 ? 2 : 1;
    }
  } else {
    transferForm.item_id = 0;
  }
};

const submitTransfer = async () => {
  if (!transferForm.item_id) {
    ElMessage.warning('请先选择需要调拨的商品');
    return;
  }
  if (transferForm.source_warehouse === transferForm.target_warehouse) {
    ElMessage.warning('目标仓库不能与源仓库相同');
    return;
  }
  transferSubmitting.value = true;
  try {
    const res: any = await createTransferLog({ ...transferForm });
    if (res.data?.code === 200) {
      ElMessage.success('调库单已创建');
      transferDrawer.value = false;
      fetchList();
      catalog.ensureLoaded(true);
    } else {
      ElMessage.error(res.data?.message || '调库失败');
    }
  } catch {
    ElMessage.error('调库提交失败');
  } finally {
    transferSubmitting.value = false;
  }
};

const calcBoxes = (row: InventoryItem) => {
  if (!row.total_amount || !row.unit_per_box || row.unit_per_box <= 0) return '-';
  return `${(row.total_amount / row.unit_per_box).toFixed(1)} 箱`;
};

onMounted(fetchList);
</script>

<template>
  <PageShell title="库存台账" subtitle="多仓实时商品库存管理、快速入库与跨仓调拨">
    <template #actions>
      <el-button @click="mapVisible = true">
        <el-icon><MapLocation /></el-icon>
        <span>仓库分布</span>
      </el-button>
      <el-button @click="openTransfer()">
        <el-icon><Switch /></el-icon>
        <span>创建调库</span>
      </el-button>
      <el-button type="primary" @click="openInbound">
        <el-icon><Plus /></el-icon>
        <span>新建入库</span>
      </el-button>
    </template>

    <template #filters>
      <div class="filter-left">
        <el-input
          v-model="query.keyword"
          placeholder="搜索型号 / 厂商 / 规格"
          clearable
          style="width: 210px"
        >
          <template #prefix>
            <el-icon><Search /></el-icon>
          </template>
        </el-input>
        <el-select v-model="query.category" placeholder="全部分类" clearable style="width: 120px" @change="handleSearch">
          <el-option v-for="opt in CATEGORY_OPTIONS" :key="opt.value" :label="opt.label" :value="opt.value" />
        </el-select>
        <el-select v-model="query.surface" placeholder="全部表面" clearable style="width: 130px" @change="handleSearch">
          <el-option v-for="opt in SURFACE_OPTIONS" :key="opt.value" :label="opt.label" :value="opt.value" />
        </el-select>
      </div>
      <div class="filter-right">
        <el-button type="primary" plain @click="handleSearch">查询</el-button>
        <el-button @click="handleReset">
          <el-icon><Refresh /></el-icon>
          <span>重置</span>
        </el-button>
      </div>
    </template>

    <el-table :data="filteredRows" v-loading="loading" height="100%" stripe style="width: 100%">
      <el-table-column prop="id" label="ID" width="64" align="center" />
      <el-table-column label="图片" width="70" align="center">
        <template #default="{ row }">
          <el-image
            v-if="row.picture"
            :src="row.picture"
            :preview-src-list="[row.picture]"
            preview-teleported
            fit="cover"
            class="thumb"
          />
          <span v-else class="no-img">-</span>
        </template>
      </el-table-column>
      <el-table-column prop="model" label="型号" min-width="130" show-overflow-tooltip>
        <template #default="{ row }">
          <span class="model-text">{{ row.model }}</span>
        </template>
      </el-table-column>
      <el-table-column prop="manufacturer" label="厂商" min-width="110" show-overflow-tooltip />
      <el-table-column prop="specification" label="规格" width="110" show-overflow-tooltip />
      <el-table-column label="分类" width="84" align="center">
        <template #default="{ row }">
          <el-tag size="small" :type="getOptionTagType(CATEGORY_OPTIONS, row.category)">
            {{ getOptionLabel(CATEGORY_OPTIONS, row.category) }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="表面" width="100" align="center">
        <template #default="{ row }">
          {{ getOptionLabel(SURFACE_OPTIONS, row.surface) }}
        </template>
      </el-table-column>
      <el-table-column prop="warehouse_num" label="仓库" width="76" align="center">
        <template #default="{ row }">
          <el-tag size="small" effect="plain">{{ row.warehouse_num }} 号仓</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="库存 / 箱数" width="136" align="right">
        <template #default="{ row }">
          <div class="stock-num">{{ row.total_amount }} {{ getUnitLabel(row.category) }}</div>
          <div class="stock-sub">{{ calcBoxes(row) }}</div>
        </template>
      </el-table-column>
      <el-table-column label="单价" width="96" align="right">
        <template #default="{ row }">
          <span class="price-text">{{ formatMoney(row.selling_price) }}</span>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="168" fixed="right" align="right">
        <template #default="{ row }">
          <el-button link type="primary" size="small" @click="openEdit(row)">编辑</el-button>
          <el-button link type="primary" size="small" @click="openTransfer(row)">调库</el-button>
          <el-button v-if="isAdmin" link type="danger" size="small" @click="handleDelete(row)">删除</el-button>
        </template>
      </el-table-column>
    </el-table>

    <template #footer>
      <el-pagination
        v-model:current-page="query.current"
        v-model:page-size="query.size"
        :total="total"
        :page-sizes="[12, 20, 50]"
        layout="total, sizes, prev, pager, next"
        background
        small
        @size-change="fetchList"
        @current-change="fetchList"
      />
    </template>
  </PageShell>

  <!-- 仓库分布图 -->
  <el-dialog v-model="mapVisible" title="线下仓库分布与编码" width="760px" align-center>
    <img :src="warehouseMapImg" alt="仓库分布" style="width: 100%; border-radius: 8px; display: block" />
  </el-dialog>

  <!-- 新建入库抽屉 -->
  <el-drawer v-model="inboundDrawer" title="新建入库单" size="460px">
    <el-form label-position="top" :model="inboundForm">
      <div class="drawer-grid">
        <el-form-item label="产品型号" required>
          <el-input v-model="inboundForm.model" placeholder="如 TA800-01" />
        </el-form-item>
        <el-form-item label="制造厂商" required>
          <el-input v-model="inboundForm.manufacturer" placeholder="厂商名称" />
        </el-form-item>
        <el-form-item label="规格">
          <el-input v-model="inboundForm.specification" placeholder="如 800x800" />
        </el-form-item>
        <el-form-item label="所在仓库">
          <el-select v-model="inboundForm.warehouse_num" style="width: 100%">
            <el-option v-for="w in WAREHOUSE_OPTIONS" :key="w.value" :label="w.label" :value="w.value" />
          </el-select>
        </el-form-item>
        <el-form-item label="产品分类">
          <el-select v-model="inboundForm.category" style="width: 100%">
            <el-option v-for="o in CATEGORY_OPTIONS" :key="o.value" :label="o.label" :value="o.value" />
          </el-select>
        </el-form-item>
        <el-form-item label="表面处理">
          <el-select v-model="inboundForm.surface" style="width: 100%">
            <el-option v-for="o in SURFACE_OPTIONS" :key="o.value" :label="o.label" :value="o.value" />
          </el-select>
        </el-form-item>
        <el-form-item label="入库数量">
          <el-input-number v-model="inboundForm.total_amount" :min="1" style="width: 100%" />
        </el-form-item>
        <el-form-item label="每箱片数">
          <el-input-number v-model="inboundForm.unit_per_box" :min="1" style="width: 100%" />
        </el-form-item>
        <el-form-item label="销售单价（元）">
          <el-input-number v-model="inboundForm.selling_price" :min="0" :precision="2" style="width: 100%" />
        </el-form-item>
      </div>
      <el-form-item label="备注">
        <el-input v-model="inboundForm.remark" type="textarea" :rows="2" placeholder="可选备注" />
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="inboundDrawer = false">取消</el-button>
      <el-button type="primary" :loading="inboundSubmitting" @click="submitInbound">确认入库</el-button>
    </template>
  </el-drawer>

  <!-- 调库抽屉 -->
  <el-drawer v-model="transferDrawer" title="创建跨仓调拨单" size="460px">
    <el-form label-position="top" :model="transferForm">
      <el-form-item label="选择调拨商品" required>
        <ProductSelect
          :model-value="transferForm.item_id || undefined"
          placeholder="输入型号 / 厂商模糊搜索商品"
          @select="handleTransferProductSelect"
        />
      </el-form-item>
      <el-alert
        v-if="transferSelectedItem"
        type="info"
        :closable="false"
        style="margin-bottom: 14px"
        :title="`当前位于 ${transferSelectedItem.warehouse_num} 号仓 · 现有库存 ${transferSelectedItem.total_amount} ${getUnitLabel(transferSelectedItem.category)}`"
      />
      <div class="drawer-grid">
        <el-form-item label="源仓库" required>
          <el-select v-model="transferForm.source_warehouse" style="width: 100%">
            <el-option v-for="w in WAREHOUSE_OPTIONS" :key="w.value" :label="w.label" :value="w.value" />
          </el-select>
        </el-form-item>
        <el-form-item label="目标仓库" required>
          <el-select v-model="transferForm.target_warehouse" style="width: 100%">
            <el-option v-for="w in WAREHOUSE_OPTIONS" :key="w.value" :label="w.label" :value="w.value" />
          </el-select>
        </el-form-item>
      </div>
      <el-form-item label="调拨备注">
        <el-input v-model="transferForm.remark" type="textarea" :rows="3" placeholder="填写调拨原因或车次" />
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="transferDrawer = false">取消</el-button>
      <el-button type="primary" :loading="transferSubmitting" @click="submitTransfer">提交调库</el-button>
    </template>
  </el-drawer>

  <!-- 编辑抽屉 -->
  <el-drawer v-model="editDrawer" title="编辑库存商品" size="460px">
    <el-form label-position="top" :model="editForm">
      <div class="drawer-grid">
        <el-form-item label="产品型号">
          <el-input v-model="editForm.model" />
        </el-form-item>
        <el-form-item label="厂商">
          <el-input v-model="editForm.manufacturer" />
        </el-form-item>
        <el-form-item label="规格">
          <el-input v-model="editForm.specification" />
        </el-form-item>
        <el-form-item label="所在仓库">
          <el-select v-model="editForm.warehouse_num" style="width: 100%">
            <el-option v-for="w in WAREHOUSE_OPTIONS" :key="w.value" :label="w.label" :value="w.value" />
          </el-select>
        </el-form-item>
        <el-form-item label="分类">
          <el-select v-model="editForm.category" style="width: 100%">
            <el-option v-for="o in CATEGORY_OPTIONS" :key="o.value" :label="o.label" :value="o.value" />
          </el-select>
        </el-form-item>
        <el-form-item label="表面">
          <el-select v-model="editForm.surface" style="width: 100%">
            <el-option v-for="o in SURFACE_OPTIONS" :key="o.value" :label="o.label" :value="o.value" />
          </el-select>
        </el-form-item>
        <el-form-item label="库存总量">
          <el-input-number v-model="editForm.total_amount" :min="0" style="width: 100%" />
        </el-form-item>
        <el-form-item label="单价（元）">
          <el-input-number v-model="editForm.selling_price" :min="0" :precision="2" style="width: 100%" />
        </el-form-item>
      </div>
      <el-form-item label="商品图片">
        <div class="upload-row">
          <el-image v-if="editForm.picture" :src="editForm.picture" fit="cover" class="thumb-lg" />
          <el-upload :show-file-list="false" :http-request="handleUploadPicture" accept="image/*">
            <el-button size="small" :loading="uploadLoading">上传新图片</el-button>
          </el-upload>
        </div>
      </el-form-item>
      <el-form-item label="备注">
        <el-input v-model="editForm.remark" type="textarea" :rows="2" />
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="editDrawer = false">取消</el-button>
      <el-button type="primary" :loading="editSubmitting" @click="submitEdit">保存修改</el-button>
    </template>
  </el-drawer>
</template>

<style scoped>
.filter-left,
.filter-right {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.thumb {
  width: 36px;
  height: 36px;
  border-radius: 6px;
  border: 1px solid var(--border-color);
}

.thumb-lg {
  width: 56px;
  height: 56px;
  border-radius: 8px;
  border: 1px solid var(--border-color);
}

.no-img {
  color: #cbd5e1;
}

.model-text {
  font-weight: 600;
  color: var(--text-primary);
}

.stock-num {
  font-weight: 600;
  color: var(--text-primary);
  line-height: 1.25;
}

.stock-sub {
  font-size: 11.5px;
  color: var(--text-muted);
}

.price-text {
  font-weight: 600;
  color: var(--brand-primary);
}

.drawer-grid {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 0 12px;
}

.upload-row {
  display: flex;
  align-items: center;
  gap: 12px;
}
</style>
