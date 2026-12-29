import { Component, inject, input, signal, computed } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { ApiService, Comment, Project, Stats, Status, Tag, Task } from '../api';

const COLUMNS: { status: Status; label: string }[] = [
  { status: 'todo', label: 'To do' },
  { status: 'doing', label: 'Doing' },
  { status: 'done', label: 'Done' },
];

@Component({
  selector: 'app-project-page',
  imports: [FormsModule, RouterLink],
  templateUrl: './project-page.html',
})
export class ProjectPage {
  private api = inject(ApiService);

  /** The project id comes from the route (withComponentInputBinding). */
  id = input.required<string>();

  protected readonly columns = COLUMNS;
  protected project = signal<Project | null>(null);
  protected tasks = signal<Task[]>([]);
  protected stats = signal<Stats | null>(null);
  protected tags = signal<Tag[]>([]);
  protected selected = signal<Task | null>(null);
  protected comments = signal<Comment[]>([]);
  protected error = signal('');

  protected newTitle = '';
  protected newComment = '';
  protected newTagName = '';

  protected byStatus = computed(() => {
    const all = this.tasks();
    return (s: Status) => all.filter((t) => t.status === s);
  });

  ngOnInit(): void {
    const pid = Number(this.id());
    this.api.project(pid).subscribe({
      next: (p) => this.project.set(p),
      error: () => this.error.set('Project not found'),
    });
    this.reload();
    this.api.tags().subscribe((t) => this.tags.set(t));
  }

  protected reload(): void {
    const pid = Number(this.id());
    this.api.tasks(pid).subscribe((t) => this.tasks.set(t));
    this.api.stats(pid).subscribe((s) => this.stats.set(s));
  }

  protected addTask(): void {
    const title = this.newTitle.trim();
    if (!title) return;
    this.api.createTask(Number(this.id()), title).subscribe(() => {
      this.newTitle = '';
      this.reload();
    });
  }

  protected move(task: Task, status: Status): void {
    this.api.setStatus(task.id, status).subscribe(() => this.reload());
  }

  protected removeTask(task: Task): void {
    this.api.deleteTask(task.id).subscribe(() => {
      if (this.selected()?.id === task.id) this.selected.set(null);
      this.reload();
    });
  }

  protected open(task: Task): void {
    this.selected.set(task);
    this.api.comments(task.id).subscribe((c) => this.comments.set(c));
  }

  protected addComment(): void {
    const task = this.selected();
    const body = this.newComment.trim();
    if (!task || !body) return;
    this.api.addComment(task.id, body).subscribe(() => {
      this.newComment = '';
      this.open(task);
    });
  }

  protected addTag(): void {
    const task = this.selected();
    const name = this.newTagName.trim();
    if (!task || !name) return;
    this.api.createTag(name).subscribe({
      next: (tag) => this.attach(task, tag.id),
      error: () => {
        // The tag exists already: take it from the list.
        const existing = this.tags().find((t) => t.name === name.toLowerCase());
        if (existing) this.attach(task, existing.id);
      },
    });
  }

  private attach(task: Task, tagId: number): void {
    this.api.attachTag(task.id, tagId).subscribe(() => {
      this.newTagName = '';
      this.api.tags().subscribe((t) => this.tags.set(t));
    });
  }
}
