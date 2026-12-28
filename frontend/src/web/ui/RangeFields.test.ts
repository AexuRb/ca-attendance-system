// @vitest-environment jsdom
import { flushPromises, mount } from "@vue/test-utils";
import { describe, expect, it, vi } from "vitest";
import RangeFields from "./RangeFields.vue";

const useWorkspace = vi.hoisted(() => vi.fn());
vi.mock("../preview/workspace", () => ({ useWorkspace }));

function render(server: ReturnType<typeof vi.fn>) {
  const notify = vi.fn();
  useWorkspace.mockReturnValue({ data: { now: Date.now(), terms: [] }, server, notify });
  const wrapper = mount(RangeFields, {
    props: { from: "", to: "" },
  });
  return { wrapper, notify };
}

describe("快捷日期", () => {
  it("正式页面从日期范围接口读取学期，本学年与本学期重合时保留选择", async () => {
    const term = { from: "2026-09-14", to: "2027-01-31" };
    const server = vi.fn().mockResolvedValue({ currentTerm: term, previousTerm: null, schoolYear: term });
    const { wrapper } = render(server);
    await flushPromises();
    expect(server).toHaveBeenCalledWith("settings/date-ranges");
    const select = wrapper.get("select");
    const options = Array.from(select.element.options);
    const find = (name: string) => options.find(o => o.text.startsWith(name))!;
    expect(find("本学期").disabled).toBe(false);
    expect(find("上学期").disabled).toBe(true);
    expect(find("本学年").disabled).toBe(false);
    await select.setValue(find("本学年").value);
    expect(wrapper.emitted("update:from")).toEqual([[term.from]]);
    expect(wrapper.emitted("update:to")).toEqual([[term.to]]);
    await wrapper.setProps(term);
    expect(select.element.selectedOptions[0].text).toBe("本学年");
    wrapper.unmount();
  });

  it("读取失败时保留手动日期，不把请求失败当作未配置", async () => {
    const { wrapper, notify } = render(vi.fn().mockRejectedValue(new Error()));
    await wrapper.setProps({ from: "2026-12-01", to: "2026-12-10" });
    await flushPromises();
    expect(notify).toHaveBeenCalledOnce();
    expect(wrapper.text()).toContain("本学期（读取失败）");
    expect(wrapper.findAll("input").map(i => i.element.value)).toEqual(["2026-12-01", "2026-12-10"]);
    wrapper.unmount();
  });
});
