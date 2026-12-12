<script setup lang="ts">
import warehouseImg from '@/assets/warehouselist.png';
</script>

<template>
  <div class="warehouse-page">
    <div class="warehouse-head">
      <div>
        <h1 class="warehouse-title">仓库分布与编码总览</h1>
        <p class="warehouse-sub">线下多仓编码及区域对应视图</p>
      </div>
    </div>
    <div class="warehouse-canvas">
      <img :src="warehouseImg" alt="仓库分布总览" class="warehouse-img" />
    </div>
  </div>
</template>

<style scoped>
.warehouse-page {
  flex: 1;
  min-height: 0;
  height: 100%;
  display: flex;
  flex-direction: column;
  gap: clamp(8px, 1.2vh, 14px);
  overflow: hidden;
}

.warehouse-head {
  flex-shrink: 0;
  padding-bottom: clamp(6px, 1vh, 10px);
  border-bottom: 1px solid var(--border-subtle);
}

.warehouse-title {
  margin: 0 !important;
  font-size: clamp(16px, 1.9vh, 19px) !important;
  font-weight: 700;
  color: var(--text-primary);
}

.warehouse-sub {
  margin: 2px 0 0;
  font-size: 12.5px;
  color: var(--text-muted);
}

.warehouse-canvas {
  flex: 1;
  min-height: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  background: var(--bg-canvas);
  border: 1px solid var(--border-color);
  border-radius: 12px;
  padding: clamp(10px, 1.4vh, 16px);
  overflow: hidden;
}

.warehouse-img {
  max-width: 100%;
  max-height: 100%;
  object-fit: contain;
  border-radius: 8px;
}
</style>
