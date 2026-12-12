<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';
import { useInventoryCatalogStore } from '@/stores/inventoryCatalog';
import type { InventoryItem } from '@/types/interfaces';
import { formatMoney, getUnitLabel } from '@/constants/enums';

const props = defineProps<{
  modelValue: number | undefined;
  placeholder?: string;
  onlyInStock?: boolean;
}>();

const emit = defineEmits<{
  (e: 'update:modelValue', value: number | undefined): void;
  (e: 'select', item: InventoryItem | undefined): void;
}>();

const catalog = useInventoryCatalogStore();
const keyword = ref('');

const options = computed(() => {
  const kw = keyword.value.trim().toLowerCase();
  return catalog.items.filter((item) => {
    if (props.onlyInStock && (!item.total_amount || item.total_amount <= 0)) {
      return false;
    }
    if (!kw) return true;
    return (
      item.model?.toLowerCase().includes(kw) ||
      item.manufacturer?.toLowerCase().includes(kw) ||
      item.specification?.toLowerCase().includes(kw) ||
      String(item.id) === kw
    );
  });
});

const handleFilter = (val: string) => {
  keyword.value = val;
};

const handleChange = (val: number | undefined) => {
  emit('update:modelValue', val);
  emit('select', val ? catalog.getById(val) : undefined);
};

onMounted(() => {
  catalog.ensureLoaded();
});
</script>

<template>
  <el-select
    :model-value="modelValue || undefined"
    filterable
    clearable
    :filter-method="handleFilter"
    :loading="catalog.loading"
    :placeholder="placeholder || '搜索型号 / 厂商 / 规格'"
    style="width: 100%"
    @update:model-value="handleChange"
    @visible-change="(open: boolean) => { if (!open) keyword = ''; }"
  >
    <el-option
      v-for="item in options"
      :key="item.id"
      :label="`${item.model}${item.specification ? ' · ' + item.specification : ''}`"
      :value="item.id"
    >
      <div class="opt-row">
        <div class="opt-left">
          <span class="opt-model">{{ item.model }}</span>
          <span class="opt-meta">{{ item.specification || '-' }} · {{ item.warehouse_num }}号仓</span>
        </div>
        <div class="opt-right">
          <span class="opt-stock" :class="{ low: (item.total_amount || 0) <= 10 }">
            余 {{ item.total_amount ?? 0 }}{{ getUnitLabel(item.category) }}
          </span>
          <span class="opt-price">{{ formatMoney(item.selling_price) }}</span>
        </div>
      </div>
    </el-option>
  </el-select>
</template>

<style scoped>
.opt-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  width: 100%;
}

.opt-left {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}

.opt-model {
  font-weight: 600;
  color: var(--text-primary);
}

.opt-meta {
  font-size: 12px;
  color: var(--text-muted);
}

.opt-right {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-shrink: 0;
  font-variant-numeric: tabular-nums;
}

.opt-stock {
  font-size: 12px;
  color: var(--success);
  font-weight: 500;
}

.opt-stock.low {
  color: var(--danger);
}

.opt-price {
  font-size: 12.5px;
  font-weight: 600;
  color: var(--brand-primary);
}
</style>
