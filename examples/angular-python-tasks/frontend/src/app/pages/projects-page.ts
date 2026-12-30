import { Component, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { ApiService, Project } from '../api';

@Component({
  selector: 'app-projects-page',
  imports: [FormsModule, RouterLink],
  templateUrl: './projects-page.html',
})
export class ProjectsPage {
  private api = inject(ApiService);

  protected projects = signal<Project[]>([]);
  protected error = signal('');
  protected newName = '';
  protected newDescription = '';

  constructor() {
    this.load();
  }

  protected load(): void {
    this.api.projects().subscribe({
      next: (list) => this.projects.set(list),
      error: () => this.error.set('No answer from the backend. Is it running on port 8000?'),
    });
  }

  protected create(): void {
    const name = this.newName.trim();
    if (!name) return;
    this.api.createProject(name, this.newDescription.trim()).subscribe({
      next: () => {
        this.newName = '';
        this.newDescription = '';
        this.load();
      },
      error: () => this.error.set('The project could not be created'),
    });
  }

  protected remove(project: Project): void {
    this.api.deleteProject(project.id).subscribe({ next: () => this.load() });
  }
}
