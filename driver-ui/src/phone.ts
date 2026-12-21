import {android,playRideSound} from './ride-alert';
import {Component,Injectable,inject} from '@angular/core';
import {CommonModule} from '@angular/common';
import {Capacitor} from '@capacitor/core';
import {NativeBiometric} from '@capgo/capacitor-native-biometric';
import type {FirebaseMessagingPlugin} from '@capacitor-firebase/messaging';
import {registerPlugin} from '@capacitor/core';
const FirebaseMessaging=registerPlugin<FirebaseMessagingPlugin>('FirebaseMessaging');
import {PhoneFeatures} from '../../shared/phone';
import {Api} from './api';
import {I18n} from './i18n';

@Injectable({providedIn:'root'})
export class Phone extends PhoneFeatures {
 constructor(){
  const api=inject(Api), language=inject(I18n);
  super(api,Capacitor.getPlatform(),NativeBiometric,FirebaseMessaging,()=>language.language()==='fr');
  if(android)this.testSound=async()=>{
   this.message='';
   try{await playRideSound()}catch{
    this.message=this.fr?'Vérifiez le volume des notifications et le mode Ne pas déranger.':'Check notification volume, ride alert settings and Do Not Disturb.';
   }
  };
  if(!this.native)return;
  void FirebaseMessaging.addListener('tokenReceived',({token})=>void this.rotated(token));
  const refresh=()=>{
   if(!api.user())return;
   if(android&&document.visibilityState==='visible')void playRideSound().catch(()=>{});
   void api.refresh();
  };
  void FirebaseMessaging.addListener('notificationReceived',refresh);
  void FirebaseMessaging.addListener('notificationActionPerformed',refresh);
 }
}
@Component({selector:'phone-settings',standalone:true,imports:[CommonModule],
 templateUrl:'../../shared/phone-settings.html',
 styles:[`
 :host{display:block}
 article{padding:20px;background:var(--ion-background-color,#fff);border:1px solid var(--line);border-radius:14px;margin-bottom:16px}
 h2{font-size:18px;margin:0 0 10px}
 .support-row{display:flex;align-items:center;justify-content:space-between;gap:12px;border-top:1px solid var(--line);padding:14px 0}
 p{font-size:14px;margin:5px 0;color:var(--muted)}
 .phone-action{min-height:44px;flex:none;padding:0 14px;border-radius:10px;background:#08745f;color:#fff;font-weight:650}
 `]})
export class PhoneSettings {phone=inject(Phone)}
