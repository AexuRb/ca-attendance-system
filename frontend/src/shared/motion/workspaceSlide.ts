import type { InjectionKey } from "vue";

export const workspaceSlideKey: InjectionKey<(update: () => void) => boolean> = Symbol("workspaceSlide");
