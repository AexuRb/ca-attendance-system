import type { MemberSummary, MemberAssessmentChanges, BulkStatusResult } from "../../features/members/memberDirectory";
import type { TrainingSession, TrainingParticipant } from "../../features/training/trainingTypes";
import type { Client, Page, Query, Versioned } from "./client";

type User = Versioned<MemberSummary>;
type Session = Versioned<TrainingSession>;
type Participant = Versioned<TrainingParticipant>;
type Duration = {
  sessionId: number;
  revision: number;
  participants: number;
  durationHours: number;
  totalHours: number;
};
type Course = Pick<
  TrainingSession,
  "title" | "trainingDate" | "startTime" | "endTime" | "description" | "location" | "speaker" | "status"
>;
type Assignment = Pick<TrainingParticipant, "studentNo" | "name" | "durationHours" | "remark">;
type Assessment = Pick<MemberSummary, "id" | "studentNo" | "name" | "disassemblyAssessment" | "osReinstallAssessment">;
export function peopleApi(request: Client) {
  return {
    members: (params: Query) => request<Page<User>>("users/page", { params }),
    selection: (params: Query) => request<number[]>("users/selection", { params }),
    grades: () => request<string[]>("users/grades"),
    create: (body: Pick<MemberSummary, "studentNo" | "name" | "role" | "phone" | "major" | "grade" | "qq">) =>
      request<User>("users", { method: "POST", body }),
    edit: (row: User, body: Partial<MemberSummary> & { reason?: string }) =>
      request<User>("users/" + row.id, { method: "PUT", body, revision: row.revision }),
    assess: (row: User, body: MemberAssessmentChanges) =>
      request<User>("users/" + row.id + "/assessments", { method: "PATCH", body, revision: row.revision }),
    bulk: (ids: number[], status: string, reason: string) =>
      request<BulkStatusResult>("users/bulk-status", { method: "PUT", body: { ids, status, reason } }),
    remove: (id: number, reason: string) => request<void>("users/" + id, { method: "DELETE", body: { reason } }),
    reset: (id: number, reason: string, newPassword?: string) =>
      request<void>("users/" + id + "/reset-password", { method: "POST", body: { reason, newPassword } }),
    unlock: (id: number) => request<void>("settings/security/unlock/" + id, { method: "POST" }),
    today: () => request<{ date: string; items: Assessment[] }>("skill-assessments/today"),
    mark: (date: string, row: Assessment, changes: Required<MemberAssessmentChanges>) =>
      request<Assessment>("skill-assessments/" + row.id, {
        method: "PATCH",
        body: {
          date,
          ...changes,
          previousDisassemblyAssessment: row.disassemblyAssessment,
          previousOsReinstallAssessment: row.osReinstallAssessment,
        },
      }),
    sessions: (params: Query) => request<Page<Session>>("trainings/page", { params }),
    saveSession: (body: Course, row?: Pick<Session, "id" | "revision">) =>
      request<Session>(row ? "trainings/" + row.id : "trainings", {
        method: row ? "PUT" : "POST",
        body,
        revision: row?.revision,
      }),
    deleteSession: (id: number, revision: string, rosterRevision: number) =>
      request<void>("trainings/" + id + "/permanent", { method: "DELETE", params: { rosterRevision }, revision }),
    archive: (row: Session) => request<void>("trainings/" + row.id, { method: "DELETE", revision: row.revision }),
    roster: (id: number, params: Query) =>
      request<Page<Participant>>("trainings/" + id + "/participants/page", { params }),
    saveParticipant: (id: number, body: Assignment, row?: Pick<Participant, "id" | "revision">) =>
      request<Participant>("trainings/" + id + "/participants" + (row ? "/" + row.id : ""), {
        method: row ? "PUT" : "POST",
        body,
        revision: row?.revision,
      }),
    removeParticipant: (row: Participant) =>
      request<void>("trainings/" + row.sessionId + "/participants/" + row.id, {
        method: "DELETE",
        revision: row.revision,
      }),
    duration: (id: number) => request<Duration>("trainings/" + id + "/duration"),
    overwrite: (preview: Pick<Duration, "sessionId" | "revision" | "participants">, durationHours: number) =>
      request<Duration>("trainings/" + preview.sessionId + "/duration", {
        method: "PUT",
        body: {
          revision: preview.revision,
          participants: preview.participants,
          durationHours,
          confirmOverwrite: true,
        },
      }),
  };
}
