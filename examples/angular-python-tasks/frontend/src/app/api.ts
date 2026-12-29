import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';

export type Status = 'todo' | 'doing' | 'done';

export interface Project {
  id: number;
  name: string;
  description: string;
  owner_id: number | null;
}

export interface Task {
  id: number;
  project_id: number;
  title: string;
  status: Status;
}

export interface Comment {
  id: number;
  task_id: number;
  body: string;
  created_at: string;
}

export interface Tag {
  id: number;
  name: string;
}

export interface Stats {
  project_id: number;
  total: number;
  by_status: Record<Status, number>;
}

/** Every call to the backend. The /api address goes to the backend through proxy.conf.json. */
@Injectable({ providedIn: 'root' })
export class ApiService {
  private http = inject(HttpClient);

  projects(): Observable<Project[]> {
    return this.http.get<Project[]>('/api/projects');
  }
  createProject(name: string, description: string): Observable<Project> {
    return this.http.post<Project>('/api/projects', { name, description });
  }
  deleteProject(id: number): Observable<void> {
    return this.http.delete<void>(`/api/projects/${id}`);
  }
  project(id: number): Observable<Project> {
    return this.http.get<Project>(`/api/projects/${id}`);
  }

  tasks(projectId: number): Observable<Task[]> {
    return this.http.get<Task[]>(`/api/projects/${projectId}/tasks`);
  }
  createTask(projectId: number, title: string): Observable<Task> {
    return this.http.post<Task>(`/api/projects/${projectId}/tasks`, { title });
  }
  setStatus(taskId: number, status: Status): Observable<Task> {
    return this.http.patch<Task>(`/api/tasks/${taskId}`, { status });
  }
  deleteTask(taskId: number): Observable<void> {
    return this.http.delete<void>(`/api/tasks/${taskId}`);
  }

  comments(taskId: number): Observable<Comment[]> {
    return this.http.get<Comment[]>(`/api/tasks/${taskId}/comments`);
  }
  addComment(taskId: number, body: string): Observable<Comment> {
    return this.http.post<Comment>(`/api/tasks/${taskId}/comments`, { body });
  }

  tags(): Observable<Tag[]> {
    return this.http.get<Tag[]>('/api/tags');
  }
  createTag(name: string): Observable<Tag> {
    return this.http.post<Tag>('/api/tags', { name });
  }
  attachTag(taskId: number, tagId: number): Observable<void> {
    return this.http.put<void>(`/api/tasks/${taskId}/tags/${tagId}`, null);
  }

  stats(projectId: number): Observable<Stats> {
    return this.http.get<Stats>(`/api/projects/${projectId}/stats`);
  }
}
