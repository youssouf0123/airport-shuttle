import {Capacitor} from '@capacitor/core';
import {App as DeviceApp} from '@capacitor/app';
import {Network} from '@capacitor/network';
import {prepareDevice,back} from '../../shared/native';
if(Capacitor.isNativePlatform()){
 prepareDevice();
 void DeviceApp.addListener('appStateChange',({isActive})=>window.dispatchEvent(new Event(isActive?'pageshow':'pagehide')));
 void Network.addListener('networkStatusChange',({connected})=>window.dispatchEvent(new Event(connected?'online':'offline')));
 if(Capacitor.getPlatform()==='android')void DeviceApp.addListener('backButton',({canGoBack})=>{
  if(back())return;
  if(canGoBack)history.back();else void DeviceApp.minimizeApp();
 });
}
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
