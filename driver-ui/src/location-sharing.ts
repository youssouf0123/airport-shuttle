import {BackgroundGeolocation} from '@capgo/background-geolocation';
import {Capacitor} from '@capacitor/core';
import {Geolocation} from '@capacitor/geolocation';
import {computed,inject,Injectable,signal} from '@angular/core';
import {Api} from './api';
import {I18n} from './i18n';

export type Duty='ONLINE'|'BREAK'|'OFFLINE';
type Presence={status:Duty;enabled:boolean;licenseExpires?:string;insuranceExpires?:string;today:string;onRoute:boolean};

@Injectable({providedIn:'root'})
export class LocationSharing {
 private api=inject(Api);
 private language=inject(I18n);
 get fr(){return this.language.language()==='fr'}
 documents=signal<Presence|null>(null);
 warnings=computed(()=>{
   const data=this.documents();
   if(!data)return [];
   const limit=new Date(Date.parse(data.today)+30*86400000).toISOString().slice(0,10);
   return [data.licenseExpires,data.insuranceExpires].flatMap((date,index)=>
      date&&date<=limit?[{date,license:index===0,expired:date<data.today}]:[]);
 });
 restricted=computed(()=>this.warnings().some(w=>w.expired));
 status=signal<Duty|undefined>(undefined);
 enabled=signal(false);
 busy=signal(false);
 message=signal('');
 prompt=signal(false);
 fix=signal<GeolocationPosition|null>(null);
 activeRide=computed(()=>this.api.trips().some(t=>['ACCEPTED','EN_ROUTE','ARRIVING','BOARDING','IN_TRANSIT'].includes(t.status)));
 private timer?:ReturnType<typeof setInterval>;
 private session=0;
 private lastSync=0;
 private reading=false;
 private owner?:number;
 readonly native=Capacitor.isNativePlatform();
 disclosure=signal(false);
 background=signal(false);
 private watcher:Promise<void>=Promise.resolve();
 private tracking=false;
 private get consent(){return 'driver.background.v1.'+this.owner}
 private track(on:boolean){
  if(!this.native||this.tracking===on)return;
  this.tracking=on;
  const session=this.session;
  this.watcher=this.watcher.then(async()=>{
   if(!on){
    this.background.set(false);
    await BackgroundGeolocation.stop().catch(()=>{});
    return;
   }
   if(!this.current(session)||!this.tracking)return;
   const base=String((globalThis as any).__AIRPORT_API_BASE__);
   const {token}=await this.api.request<{token:string}>('/availability/native-grant','POST');
   if(!this.current(session)||!this.tracking)return;
   await BackgroundGeolocation.start({
    backgroundTitle:'Shuttle Driver',
    backgroundMessage:this.fr?'En ligne · Votre position est partagée':'Online · Sharing your location',
    stale:false,distanceFilter:0,minIntervalMs:15000,
    url:base+'/api/availability/native-fix',
    headers:{'X-Shuttle-Request':'1','X-Shuttle-Location':token}
   },(_,error)=>{
    if(error&&this.current(session)&&this.tracking)this.trackingFailed();
   });
   if(this.current(session)&&this.tracking)this.background.set(true);
  }).catch(()=>{if(this.current(session)&&this.tracking)this.trackingFailed()});
 }
 private trackingFailed(){
  this.track(false);
  this.message.set(this.fr?'Suivi en arrière-plan indisponible. Gardez l’application ouverte.':'Background tracking unavailable. Keep the app open.');
 }
 async allowBackground(){
  this.disclosure.set(false);
  if(!this.owner)return;
  localStorage.setItem(this.consent,'yes');
  if(this.status()==='ONLINE'){this.message.set('');this.track(true)}
  else await this.change('ONLINE');
 }

 start(){
  this.stop();
  this.owner=this.api.user()?.id;
  void this.sync();
  this.timer=setInterval(()=>this.tick(),10000);
 }
 stop(){
  clearInterval(this.timer);
  this.track(false);this.disclosure.set(false);
  this.session++;
  this.owner=undefined;
  this.documents.set(null);
  this.status.set(undefined);
  this.enabled.set(false);
  this.prompt.set(false);
  this.message.set('');
  this.fix.set(null);
  this.busy.set(false);
  this.reading=false;
 }
 private current(token:number){return token===this.session&&this.owner!=null&&this.owner===this.api.user()?.id}
 private apply(data:Presence){
  this.documents.set(data);
  this.status.set(data.status);
  this.enabled.set(!!data.enabled);
  this.lastSync=Date.now();
  if(data.status!=='ONLINE'||!data.enabled){this.fix.set(null);this.track(false)}
  else if(this.native&&localStorage.getItem(this.consent)==='yes'&&!document.hidden)this.track(true);
 }
 private async sync(){
  if(this.busy())return;
  const token=this.session;
  this.busy.set(true);
  try{
   const renew=this.status()&&this.status()!=='OFFLINE';
   const result=await this.api.request<Presence>(renew?'/availability/heartbeat':'/availability',renew?'PUT':'GET');
   if(this.current(token))this.apply(result);
  }catch(e){if(this.current(token)){this.message.set(String(e));this.fix.set(null)}}
  finally{if(this.current(token))this.busy.set(false)}
  if(this.current(token))this.tick(false);
 }
 tick(check=true){
  if(document.hidden||this.busy()||this.reading)return;
  if(check&&(!this.status()||Date.now()-this.lastSync>=55000)){void this.sync();return}
  if(this.status()!=='ONLINE'||!this.enabled())return;
  const previous=this.fix();
  if(!previous||Date.now()-previous.timestamp>=(this.activeRide()?8000:28000))void this.locate(false);
 }
 async save(enabled:boolean){
  if(this.busy()||!this.status())return;
  if(!enabled&&(this.activeRide()||this.status()==='ONLINE'))return;
  const token=this.session;
  this.busy.set(true);
  this.message.set('');
  try{
   const data=await this.api.request<Presence>('/availability/preference','PUT',{enabled});
   if(this.current(token))this.apply(data);
  }catch(e){if(this.current(token))this.message.set(String(e))}
  finally{if(this.current(token))this.busy.set(false)}
 }
 async change(next:Duty){
  if(this.busy()||next===this.status())return;
  if(next==='ONLINE'){
   if(!this.enabled()){this.prompt.set(true);return}
   if(this.native&&localStorage.getItem(this.consent)!=='yes'){this.disclosure.set(true);return}
   return this.locate(true);
  }
  if(this.activeRide())return;
  const token=++this.session;
  this.reading=false;
  this.busy.set(true);
  this.message.set('');
  try{
   const data=await this.api.request<Presence>('/availability','PUT',{status:next});
   if(this.current(token))this.apply(data);
  }catch(e){if(this.current(token))this.message.set(String(e))}
  finally{if(this.current(token))this.busy.set(false)}
 }
 private async locate(join:boolean){
  if(this.reading)return;
  const token=this.session;
  this.reading=true;
  if(join)this.busy.set(true);
  try{
   let p:GeolocationPosition;
   try{
    const options={enableHighAccuracy:join||this.activeRide(),maximumAge:0,timeout:15000};
    p=Capacitor.isNativePlatform()?await Geolocation.getCurrentPosition(options) as unknown as GeolocationPosition:await new Promise<GeolocationPosition>((resolve,reject)=>
     navigator.geolocation.getCurrentPosition(resolve,reject,options));
   }catch(e){
    if(!this.current(token))return;
    this.fix.set(null);
    this.message.set(['1','OS-PLUG-GLOC-0003'].includes(String((e as GeolocationPositionError)?.code))?
     (this.fr?'Autorisez la localisation dans les paramètres, puis sélectionnez En ligne.':'Allow Location in Settings, then select Online.'):
     (this.fr?'Position indisponible. Vérifiez le GPS et la connexion sécurisée.':'Location unavailable. Check GPS and use HTTPS or localhost.'));
    if(!join){
     await this.api.request('/availability/location','DELETE');
     if(this.current(token)){this.status.set('OFFLINE');this.track(false)}
    }
    return;
   }
   if(!this.current(token)||document.hidden)return;
   const position={lat:p.coords.latitude,lng:p.coords.longitude};
   if(join){
    const data=await this.api.request<Presence>('/availability','PUT',{status:'ONLINE',position});
    if(this.current(token))this.apply(data);
   }else await this.api.request('/availability/location','PUT',position);
   if(this.current(token)){this.fix.set(p);this.message.set('')}
  }catch(e){
   if(this.current(token)){this.fix.set(null);this.message.set(String(e));this.lastSync=0}
  }finally{if(this.current(token)){this.reading=false;if(join)this.busy.set(false)}}
 }
}
