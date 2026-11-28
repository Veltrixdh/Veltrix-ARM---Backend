import { and, desc, eq, sql } from "drizzle-orm";
import { firstPage, pageInfo, textMatches, type PageParams } from "../common/pagination.js";
import type { Db } from "../../../infrastructure/db/client.js";
import { deleteInOrg, findInOrg, updateInOrg } from "../../../infrastructure/db/scoped.js";
import { deliverables, projects, risks, tasks, teamMembers } from "../../../infrastructure/db/schema.js";
import { HttpError } from "../../../presentation/http/http.js";
import { newId } from "../../domain/common/ids.js";

export type ProjectStatus = "planning" | "active" | "blocked" | "completed";
export type TaskStatus = "todo" | "in_progress" | "review" | "done";
export type Project = typeof projects.$inferSelect;
export type Task = typeof tasks.$inferSelect;
export type Deliverable = typeof deliverables.$inferSelect;
export type Risk = typeof risks.$inferSelect;
export type TeamMember = typeof teamMembers.$inferSelect;

const notFound = "Proyecto no encontrado";
const in30Days = () => new Date(Date.now() + 30 * 86400000).toISOString().slice(0, 10);

export async function listProjects(db: Db, organizationId: string, page: PageParams = firstPage(), search?: string) {
  const where = and(eq(projects.organizationId, organizationId), search ? textMatches(sql`(${projects.name} || ' ' || ${projects.clientName})`, search) : undefined);
  const [projectRows, [{ total }], team] = await Promise.all([
    db.select().from(projects).where(where).orderBy(desc(projects.createdAt)).limit(page.limit).offset(page.offset),
    db.select({ total: sql<number>`count(*)::int` }).from(projects).where(where),
    db.select().from(teamMembers).where(eq(teamMembers.organizationId, organizationId)).limit(500)
  ]);
  return { projects: projectRows, team, page: pageInfo(page, projectRows.length, total) };
}

export const getProject = (db: Db, organizationId: string, id: string) => findInOrg(db, projects, organizationId, id, notFound);

export async function getProjectDetail(db: Db, organizationId: string, id: string) {
  const project = await getProject(db, organizationId, id);
  const [taskRows, deliverableRows, riskRows] = await Promise.all([
    db.select().from(tasks).where(eq(tasks.projectId, id)).orderBy(tasks.createdAt),
    db.select().from(deliverables).where(eq(deliverables.projectId, id)),
    db.select().from(risks).where(eq(risks.projectId, id))
  ]);
  return { project, tasks: taskRows, deliverables: deliverableRows, risks: riskRows };
}

export async function createProject(db: Db, organizationId: string, input: { name: string; clientName: string; dueDate?: string; status?: ProjectStatus; ownerId?: string }) {
  const project: Project = { id: newId("project"), organizationId, opportunityId: null, clientName: input.clientName, name: input.name, status: input.status ?? "planning", dueDate: input.dueDate ?? in30Days(), ownerId: input.ownerId ?? null, createdAt: new Date().toISOString() };
  await db.insert(projects).values(project);
  return project;
}

export async function createProjectFromOpportunity(db: Db, opportunity: { id: string; organizationId: string; name: string; companyName: string; stage: string }) {
  if (opportunity.stage !== "won") throw new HttpError(409, "La oportunidad debe estar ganada");
  const [existing] = await db.select({ id: projects.id }).from(projects).where(eq(projects.opportunityId, opportunity.id)).limit(1);
  if (existing) throw new HttpError(409, "Esta oportunidad ya tiene un proyecto");
  return db.transaction(async (tx) => {
    const project: Project = { id: newId("project"), organizationId: opportunity.organizationId, opportunityId: opportunity.id, clientName: opportunity.companyName, name: opportunity.name, status: "planning", dueDate: in30Days(), ownerId: null, createdAt: new Date().toISOString() };
    await tx.insert(projects).values(project);
    const titles: [string, Task["priority"]][] = [["Reunión inicial con el cliente", "high"], ["Definir alcance y entregables", "high"], ["Preparar plan de trabajo", "medium"]];
    await tx.insert(tasks).values(titles.map(([title, priority]) => ({ id: newId("task"), projectId: project.id, title, priority })));
    return project;
  });
}

export const updateProject = (db: Db, organizationId: string, id: string, input: Partial<Pick<Project, "name" | "clientName" | "status" | "dueDate" | "ownerId">>) =>
  updateInOrg(db, projects, organizationId, id, input, notFound);

export const deleteProject = (db: Db, organizationId: string, id: string) => deleteInOrg(db, projects, organizationId, id, notFound);

export type TaskInput = { title: string; status?: TaskStatus; priority?: Task["priority"]; assigneeId?: string | null; dueDate?: string | null };

export async function createTask(db: Db, organizationId: string, projectId: string, input: TaskInput) {
  await getProject(db, organizationId, projectId);
  const [task] = await db.insert(tasks).values({ id: newId("task"), projectId, ...input }).returning();
  return task;
}

export async function updateTask(db: Db, organizationId: string, projectId: string, taskId: string, input: Partial<TaskInput>) {
  await getProject(db, organizationId, projectId);
  const clean = Object.fromEntries(Object.entries(input).filter(([, value]) => value !== undefined));
  const [task] = Object.keys(clean).length
    ? await db.update(tasks).set(clean).where(and(eq(tasks.id, taskId), eq(tasks.projectId, projectId))).returning()
    : await db.select().from(tasks).where(and(eq(tasks.id, taskId), eq(tasks.projectId, projectId)));
  if (!task) throw new HttpError(404, "Tarea no encontrada");
  return task;
}

export async function deleteTask(db: Db, organizationId: string, projectId: string, taskId: string) {
  await getProject(db, organizationId, projectId);
  const deleted = await db.delete(tasks).where(and(eq(tasks.id, taskId), eq(tasks.projectId, projectId))).returning({ id: tasks.id });
  if (!deleted.length) throw new HttpError(404, "Tarea no encontrada");
}
