import { Component } from '@angular/core';
import { bootstrapApplication } from '@angular/platform-browser';
import { provideIonicAngular } from '@ionic/angular/standalone';
import { provideRouter,RouterOutlet,Routes } from '@angular/router';
import { Shell } from './shell';
import { ROLE } from './api';
const routes:Routes=[
 {path:'',loadComponent:()=>import('./driver').then(m=>m.Driver)},
 {path:'history',loadComponent:()=>import('./history').then(m=>m.DriverHistory)},
 {path:'earnings',loadComponent:()=>import('./earnings').then(m=>m.DriverEarnings)},
 {path:'profile',loadComponent:()=>import('./profile').then(m=>m.Profile)},
 {path:'profile/info',loadComponent:()=>import('./profile').then(m=>m.ProfileInfo)},
 {path:'settings',loadComponent:()=>import('./support-pages').then(m=>m.SettingsPage)},
 {path:'help',loadComponent:()=>import('./support-pages').then(m=>m.HelpPage)},
 {path:'**',redirectTo:''}
];
@Component({selector:'app-root',standalone:true,imports:[Shell,RouterOutlet],template:'<shuttle-shell><ng-template><router-outlet /></ng-template></shuttle-shell>'}) class App {}
bootstrapApplication(App,{providers:[provideIonicAngular({mode:'md'}),provideRouter(routes),{provide:ROLE,useValue:'DRIVER'}]}).catch(console.error);
