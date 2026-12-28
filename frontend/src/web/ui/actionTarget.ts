import type { ComputedRef, InjectionKey } from "vue";

// A single action follows its page between the desktop toolbar and inline controls.
export const actionTarget: InjectionKey<ComputedRef<HTMLElement | undefined>> = Symbol("actionTarget");
