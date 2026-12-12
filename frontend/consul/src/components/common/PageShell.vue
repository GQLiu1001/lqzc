<script setup lang="ts">
defineProps<{
  title?: string;
  subtitle?: string;
}>();
</script>

<template>
  <div class="shell">
    <header v-if="title || $slots.actions" class="shell-head">
      <div class="shell-title-group">
        <h1 v-if="title" class="shell-title">{{ title }}</h1>
        <p v-if="subtitle" class="shell-sub">{{ subtitle }}</p>
      </div>
      <div v-if="$slots.actions" class="shell-actions">
        <slot name="actions" />
      </div>
    </header>

    <div v-if="$slots.tabs" class="shell-tabs">
      <slot name="tabs" />
    </div>

    <section v-if="$slots.filters" class="shell-filters">
      <slot name="filters" />
    </section>

    <section class="shell-body">
      <slot />
    </section>

    <footer v-if="$slots.footer" class="shell-footer">
      <slot name="footer" />
    </footer>
  </div>
</template>

<style scoped>
.shell {
  flex: 1;
  min-height: 0;
  height: 100%;
  display: flex;
  flex-direction: column;
  gap: clamp(8px, 1.1vh, 12px);
  overflow: hidden;
}

.shell-head {
  flex-shrink: 0;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
}

.shell-title-group {
  display: flex;
  align-items: baseline;
  gap: 10px;
  min-width: 0;
}

.shell-title {
  margin: 0 !important;
  font-size: clamp(16px, 1.85vh, 19px) !important;
  font-weight: 700;
  color: var(--text-primary);
  letter-spacing: -0.01em;
  line-height: 1.25;
}

.shell-sub {
  margin: 0;
  font-size: 12.5px;
  color: var(--text-muted);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.shell-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.shell-tabs {
  flex-shrink: 0;
}

.shell-filters {
  flex-shrink: 0;
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px 12px;
  padding: clamp(8px, 1vh, 11px) clamp(10px, 1.2vw, 14px);
  background: var(--bg-canvas);
  border: 1px solid var(--border-subtle);
  border-radius: 10px;
}

.shell-body {
  flex: 1;
  min-height: 0;
  display: flex;
  flex-direction: column;
  overflow: hidden;
}

.shell-footer {
  flex-shrink: 0;
  display: flex;
  align-items: center;
  justify-content: flex-end;
  padding-top: 2px;
}
</style>
