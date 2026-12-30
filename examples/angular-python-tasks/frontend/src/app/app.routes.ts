import { Routes } from '@angular/router';
import { ProjectsPage } from './pages/projects-page';
import { ProjectPage } from './pages/project-page';

export const routes: Routes = [
  { path: '', component: ProjectsPage },
  { path: 'projects/:id', component: ProjectPage },
  { path: '**', redirectTo: '' },
];
