import { Component } from '@angular/core';
import { bootstrapApplication } from '@angular/platform-browser';
import { provideIonicAngular } from '@ionic/angular/standalone';
import { provideRouter,RouterOutlet,Routes } from '@angular/router';
import { Shell } from './shell';
import { ROLE } from './api';
const routes:Routes=[
 {path:'live-map',loadComponent:()=>import('./live-map').then(m=>m.LiveMap)},
 {path:'fleet-care',loadComponent:()=>import('./fleet-care').then(m=>m.FleetCare)},
 {path:'control',loadComponent:()=>import('./control').then(m=>m.Control)},
 {path:'system-health',loadComponent:()=>import('./system-health').then(m=>m.SystemHealth)},
 {path:'finance',loadComponent:()=>import('./finance').then(m=>m.CompanyFinance)},
 {path:'reports',loadComponent:()=>import('./report-inbox').then(m=>m.ReportInbox)},
 {path:'drivers/assign',loadComponent:()=>import('./fleet-management').then(m=>m.FleetManagement)},
 {path:'drivers',loadComponent:()=>import('./fleet-management').then(m=>m.FleetManagement)},
 {path:'history',loadComponent:()=>import('./history').then(m=>m.DispatcherHistory)},
 {path:'earnings',loadComponent:()=>import('./earnings').then(m=>m.DispatcherEarnings)},
 {path:'shared-rides',loadComponent:()=>import('./shared-rides').then(m=>m.DispatcherSharedRides)},
 {path:'profile/info',loadComponent:()=>import('./profile').then(m=>m.ProfileInfo)},
 {path:'profile',loadComponent:()=>import('./profile').then(m=>m.Profile)},
 {path:'settings',loadComponent:()=>import('./support-pages').then(m=>m.SettingsPage)},
 {path:'help',loadComponent:()=>import('./support-pages').then(m=>m.HelpPage)},
 {path:'',pathMatch:'full',loadComponent:()=>import('./dispatcher').then(m=>m.Dispatcher)},
 {path:'**',redirectTo:''}
];
@Component({selector:'app-root',standalone:true,imports:[Shell,RouterOutlet],template:'<shuttle-shell><ng-template><router-outlet /></ng-template></shuttle-shell>'}) class App {}
bootstrapApplication(App,{providers:[provideIonicAngular({mode:'md'}),provideRouter(routes),{provide:ROLE,useValue:'DISPATCHER'}]}).catch(console.error);
