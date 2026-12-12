import { defineStore } from 'pinia';
import { computed, ref } from 'vue';
import { getInventoryItems } from '@/api/inventory';
import type { InventoryItem } from '@/types/interfaces';

export const useInventoryCatalogStore = defineStore('inventoryCatalog', () => {
  const items = ref<InventoryItem[]>([]);
  const loaded = ref(false);
  const loading = ref(false);

  const byId = computed(() => {
    const map = new Map<number, InventoryItem>();
    for (const item of items.value) {
      map.set(item.id, item);
    }
    return map;
  });

  const ensureLoaded = async (force = false) => {
    if ((loaded.value && !force) || loading.value) return;
    loading.value = true;
    try {
      const res: any = await getInventoryItems({ current: 1, size: 500 });
      const body = res.data;
      if (body?.code === 200 && body.data?.records) {
        items.value = body.data.records;
        loaded.value = true;
      }
    } catch (err) {
      console.error('加载商品目录缓存失败:', err);
    } finally {
      loading.value = false;
    }
  };

  const getById = (id?: number | null): InventoryItem | undefined => {
    if (id == null) return undefined;
    return byId.value.get(id);
  };

  const formatItemLabel = (id?: number | null): string => {
    const item = getById(id);
    if (!item) return id ? `#${id}` : '-';
    return item.specification ? `${item.model} (${item.specification})` : item.model;
  };

  return {
    items,
    loaded,
    loading,
    byId,
    ensureLoaded,
    getById,
    formatItemLabel
  };
});
