import type { Client, Query, Versioned } from "./client";
import type { RepairCase, RepairCaseForm, RepairPage } from "../../features/repairs/repairTypes";
import type { Notice } from "../business/affairs";
type Repair = Versioned<RepairCase>;
type Public = Omit<Notice, "revision" | "publicVisible" | "state">;
type Managed = Pick<Notice, "revision" | "publicVisible" | "state"> & {
  notice: Public;
  updatedAt: number;
  displayState: string;
};
export function affairsApi(send: Client) {
  return {
    feed: (page = 1) => send<Public[]>("announcements", { params: { page } }),
    manage: (page = 1) => send<Managed[]>("announcements/manage", { params: { page } }),
    publish: ({ id, ...body }: Notice) =>
      send<Managed>(id ? "announcements/" + id : "announcements", { body, method: id ? "PUT" : "POST" }),
    withdraw: ({ id, revision }: Public & { revision: number }) =>
      send<Managed>("announcements/" + id + "/withdraw", { method: "POST", params: { revision } }),
    erase: ({ id, revision }: Notice) => send<void>("announcements/" + id, { method: "DELETE", params: { revision } }),
    repairs: (params: Query) => send<RepairPage & { items: Repair[] }>("repairs", { params }),
    handlers: (keyword: string) =>
      send<{ id: number; name: string; studentNo: string }[]>("repairs/handler-candidates", { params: { keyword } }),
    save: (
      {
        id,
        completedAt,
        agreementType,
        ownerName,
        ownerPhone,
        deviceType,
        deviceBrand,
        deviceModel,
        accessories,
        faultDescription,
        serviceDescription,
        dataBackupConfirmed,
        riskAcknowledged,
        privacyAcknowledged,
        status,
        receivedAt,
        handlerName,
        remark,
        intake,
        intakeRevision,
      }: RepairCaseForm & { intake?: import("../business/repair/intake").Intake; intakeRevision?: string },
      handlerUserId: number,
      version: { requestId: string } | { revision: string },
    ) =>
      send<Repair>(id ? "repairs/" + id : "repairs", {
        method: id ? "PUT" : "POST",
        ...version,
        body: {
          agreementType,
          ownerName,
          ownerPhone,
          deviceType,
          deviceBrand,
          deviceModel,
          accessories,
          faultDescription,
          serviceDescription,
          dataBackupConfirmed,
          riskAcknowledged,
          privacyAcknowledged,
          status,
          receivedAt,
          handlerName,
          remark,
          intake,
          intakeRevision,
          handlerUserId,
          completedAt: completedAt || null,
        },
      }),
    bin: () => send<Repair[]>("repairs/recycle-bin"),
    remove: (r: Repair) => send<Repair>("repairs/" + r.id, { method: "DELETE", revision: r.revision }),
    restore: (r: Repair) => send<Repair>("repairs/" + r.id + "/restore", { method: "POST", revision: r.revision }),
    purge: (r: Pick<Repair, "id" | "caseNo" | "revision">) =>
      send<unknown>("repairs/" + r.id + "/purge", {
        method: "POST",
        revision: r.revision,
        body: { caseNo: r.caseNo },
      }),
    agreement: (id: number) => send<Blob>("repairs/" + id + "/agreement", { blob: true }),
    export: (params: Query) => send<Blob>("repairs/export", { params, blob: true }),
  };
}
