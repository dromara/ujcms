import { defineStore } from 'pinia';
import { queryLayoutVariantBySurface } from '@/api/system';

// Surfaces match LayoutVariantCatalog.SURFACE_* on the backend.
type Surface = 'channel' | 'article' | 'topic';

interface VariantRow {
  surface: Surface;
  value: string;
  label: string;
  order: number;
  // Theme variant's template binding — used to annotate template dropdowns
  // with variant labels (template-track-variants Q3).
  template?: string | null;
}

/**
 * Caches per-surface variant lists fetched from
 * /api/backend/core/layout-variant/by-surface/{surface} — the active-theme-declared
 * catalog (labels from the theme manifest), consumed by the builder's variant
 * switcher and TemplateSelect's option annotation.
 *
 * The variant catalog is read-only, served straight from the composition
 * snapshot. It changes on a manifest rescan, a theme activation or an install, so TemplateSelect and the builder
 * fetch it fresh on every mount; the store only shares the last result between components (optionsFor) and
 * collapses concurrent requests.
 */
export const useLayoutVariantStore = defineStore('ujcmsLayoutVariantStore', {
  state: () => ({
    optionsByKey: {} as Record<string, VariantRow[] | undefined>,
    inflight: {} as Record<string, Promise<VariantRow[]> | undefined>,
  }),
  actions: {
    optionsFor(surface: Surface): VariantRow[] {
      return this.optionsByKey[surface] ?? [];
    },
    // fresh：不用已缓存的结果，重新请求（同一时刻的并发请求仍只发一次）。变体标签与模板绑定随主题清单重扫、
    // 主题启用、安装而变，这些入口分散在多个界面；表单、构建器打开时各取一次最新的，不靠逐处失效缓存
    async fetchBySurface(surface: Surface, fresh = false): Promise<VariantRow[]> {
      if (!fresh && this.optionsByKey[surface]) return this.optionsByKey[surface] as VariantRow[];
      let pending = this.inflight[surface];
      if (!pending) {
        pending = (async () => {
          const rows = (await queryLayoutVariantBySurface(surface)) as VariantRow[];
          this.optionsByKey[surface] = rows;
          return rows;
        })();
        this.inflight[surface] = pending;
      }
      try {
        return await pending;
      } finally {
        this.inflight[surface] = undefined;
      }
    },
  },
});
