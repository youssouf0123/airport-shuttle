import { Component } from '@angular/core';
import { bootstrapApplication } from '@angular/platform-browser';
import { provideIonicAngular } from '@ionic/angular/standalone';
import { provideRouter,RouterOutlet,Routes } from '@angular/router';
import { Shell } from './shell';
import { ROLE } from './api';
import { Driver } from './driver';
import { Profile, ProfileInfo } from './profile';
import { SettingsPage, HelpPage } from './support-pages';
import { DriverHistory } from './history';
import { DriverEarnings } from './earnings';
const routes:Routes=[{path:'',component:Driver},{path:'history',component:DriverHistory},{path:'earnings',component:DriverEarnings},{path:'profile',component:Profile},{path:'profile/info',component:ProfileInfo},{path:'settings',component:SettingsPage},{path:'help',component:HelpPage},{path:'**',redirectTo:''}];
@Component({selector:'app-root',standalone:true,imports:[Shell,RouterOutlet],template:'<shuttle-shell><ng-template><router-outlet /></ng-template></shuttle-shell>'}) class App {}
bootstrapApplication(App,{providers:[provideIonicAngular({mode:'md'}),provideRouter(routes),{provide:ROLE,useValue:'DRIVER'}]}).catch(console.error);
