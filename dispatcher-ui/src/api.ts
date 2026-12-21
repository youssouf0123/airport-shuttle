import { Location as AppLocation } from '@angular/common';
import { Subject } from 'rxjs';
import { untracked, Injectable, InjectionToken, inject, signal, effect } from '@angular/core';
export const ROLE = new InjectionToken<string>('role');
export interface User { licenseExpires?:string; onDuty?:number; dispatchAccess?:string; id:number;name:string;email:string;phone:string|null;address?:string|null;role:string;vehicle:string;vehicleId:number|null;vehicleLabel:string|null;active:boolean;averageRating:number|null;ratingCount:number;seats:number;luggageCapacity:number;hasLicenseDocument?:boolean;licenseFileName?:string|null;licenseContentType?:string|null }
export interface Vehicle { insuranceExpires?:string; id:number;year:number;make:string;model:string;color:string;doors:string;seatbelts:number;wheelchairRamp:boolean;licensePlate:string|null;vin:string|null;engineType:string|null;mileage:number|null;active:boolean;driverId:number|null;driverName:string|null;driverPhone:string|null;driverEmail?:string|null }
export interface VehicleReference { years:number[];makes:string[];models:string[];engineTypes:string[] }
export interface Location {id:number;name:string;detail:string;lat:number;lng:number;airport:boolean}
export interface PlaceSuggestion {name:string;detail:string;lat:number;lng:number;airport:boolean}
export interface Trip {offerUntil?:string|null;offerFailures:number;id:number;passengerId:number;passengerName:string;driverId:number|null;sharedGroupId:number|null;driverName:string|null;vehicle:string|null;pickup:Location;destination:Location;via:Location|null;viaCompleted:boolean;flight:string;pickupAt:string;passengers:number;bags:number;notes:string;dispatchNotes:string;status:string;rideType:string;fareCents:number;distanceKm:number|null;fareRateCentsPerKm:number;fareDiscountPercent:number;usdToXof:number;fareXof:number;balanceXof?:number|null;version:number;driverLat:number|null;driverLng:number|null;locationAt:string|null;etaMinutes:number|null;arrivedAt:string|null;waitSeconds:number|null;cancellationReason:string|null;passengerPhone:string|null;driverPhone:string|null;driverEmail:string|null;createdAt:string;updatedAt:string}
export interface AssignmentOption {driverId:number;driverName:string;vehicle:string|null;available:boolean;capacityAvailable:boolean;vehicleCapacity:number;passengersNeeded:number;conflictCount:number;nextConflictAt:string|null}
export interface Notice {id:number;tripId:number;message:string;createdAt:string;readAt:string|null}
export interface TripEvent {id:number;status:string;detail:string;createdAt:string;actor:string}
export interface HistoryTrip {trip:Trip;passengerEmail:string;passengerPhone:string|null;passengerAddress?:string|null;driverEmail:string|null;driverPhone:string|null;driverAddress:string|null;ratingScore:number|null;ratingComment:string|null}
export interface HistoryPage {content:HistoryTrip[];page:number;size:number;totalElements:number;totalPages:number}
export interface DispatcherQueuePage {documentAlerts:{kind:string;label:string;expires:string}[];autoAssign:boolean;assignmentNotices:{escalation:number;id:number;tripId:number;message:string}[];content:Trip[];page:number;size:number;totalElements:number;totalPages:number;pendingCount:number;activeCount:number;completedTodayCount:number;attentionReasons?:Record<number,string>}
export const isActive=(t:Trip)=>!['COMPLETED','CANCELLED'].includes(t.status);
export const statusLabel=(s:string)=>({REQUESTED:'Awaiting dispatch',ASSIGNED:'Awaiting driver',ACCEPTED:'Driver confirmed',EN_ROUTE:'On the way',ARRIVING:'Arriving',BOARDING:'Boarding',IN_TRANSIT:'On board',COMPLETED:'Completed',CANCELLED:'Cancelled'}[s]||s);
export class ApiError extends Error {constructor(message:string,public status:number){super(message)}}
@Injectable({providedIn:'root'})
export class Api {
 get administrator(){return this.user()?.dispatchAccess==='ADMINISTRATOR'}
 get manager(){return this.administrator||this.user()?.dispatchAccess==='MANAGER'}
 get allowedPage(){
  if(this.pagePath==='/control')return this.administrator;
  return this.manager||!['/fleet-care','/drivers','/drivers/assign','/system-health','/finance','/earnings'].includes(this.pagePath);
 }
 care=signal<{documents:number;missing:number;service:number}|null>(null);
 private careVersion=0;
 async refreshCare(){
  const version=++this.careVersion;
  if(!this.manager){this.care.set(null);return}
  try{
   const counts=await this.request<{documents:number;missing:number;service:number}>('/fleet-care/summary');
   if(version===this.careVersion&&this.manager)this.care.set(counts);
  }catch{if(version===this.careVersion)this.care.set(null)}
 }
 private location=inject(AppLocation);
 readonly directoryRefresh=new Subject<void>();
 invalidateRoster(){this.rosterExpires=0;this.rosterVersion++}
 private rosterExpires=0;
 private directoryExpires=0;
 private sessionCheck=0;
 private rosterVersion=0;
 private forceQueued=false;
 private get pagePath(){return this.location.path().split(/[?#]/)[0].replace(/\/$/,'')}
 private get onDirectory(){return ['/drivers','/drivers/assign'].includes(this.location.path().split(/[?#]/)[0].replace(/\/$/,''))}
 role=inject(ROLE);user=signal<User|null>(null);avatar=signal<string|null>(null);trips=signal<Trip[]>([]);locations=signal<Location[]>([]);drivers=signal<User[]>([]);vehicles=signal<Vehicle[]>([]);notices=signal<Notice[]>([]);
 error=signal('');success=signal('');busy=signal(false);online=signal(true);loaded=signal(false);queuePage=signal<DispatcherQueuePage|null>(null);queueRequest={page:0,size:5,status:'active',search:''};private refreshing=false;private refreshQueued=false;
 private session=0;
 private accountHeaders():Record<string,string>{
  const user=this.user();
  return user?{'X-Shuttle-Account':String(user.id)}:{};
 }
 private checkSession(session:number){
  if(session!==this.session)throw new DOMException('Account changed','AbortError');
 }
 private setAvatar(value:string|null){
  const previous=untracked(this.avatar);
  if(previous!==value&&previous?.startsWith('blob:'))URL.revokeObjectURL(previous);
  this.avatar.set(value);
 }
 private avatarKey(user:User){return `airport-shuttle-avatar:${this.role.toLowerCase()}:${user.id}`}
 constructor(){
  this.location.onUrlChange(()=>{if(this.user()&&this.loaded())void this.refresh(true)});
  effect(()=>{const user=this.user();this.setAvatar(user?localStorage.getItem(this.avatarKey(user)):null)})}
 async request<T>(path:string,method='GET',body?:unknown,cancel?:AbortSignal):Promise<T>{
  const apiBase=String((globalThis as any).__AIRPORT_API_BASE__||'').replace(/\/$/,'');
  const timeout=AbortSignal.timeout(15000);
  const signal=cancel&&AbortSignal.any?AbortSignal.any([cancel,timeout]):timeout;
  const session=this.session;const res=await fetch(apiBase+'/api'+path,{method,credentials:apiBase?'include':'same-origin',headers:{...this.accountHeaders(),'Content-Type':'application/json','X-Shuttle-Request':'1','X-Shuttle-Role':this.role},body:body===undefined?undefined:JSON.stringify(body),signal});
  this.checkSession(session);if(!res.ok){let message='Request failed. Please try again.';try{message=(await res.json()).message||message}catch{}this.checkSession(session);if(res.status===401&&this.user()){this.user.set(null);this.clearData();this.error.set(message)}throw new ApiError(message,res.status)}
  if(method!=='GET'&&/^\/(drivers|vehicles)(\/|$)/.test(path)){
   this.rosterExpires=0;
   this.rosterVersion++;
   void this.refreshCare();
  }
  const text=await res.text();this.checkSession(session);return (text?JSON.parse(text):null) as T;
 }
 private apiUrl(path:string){const apiBase=String((globalThis as any).__AIRPORT_API_BASE__||'').replace(/\/$/,'');return {url:apiBase+'/api'+path,credentials:apiBase?'include' as RequestCredentials:'same-origin' as RequestCredentials}}
 async file(path:string):Promise<Blob>{const {url,credentials}=this.apiUrl(path);const session=this.session;const res=await fetch(url,{credentials,headers:{...this.accountHeaders(),'X-Shuttle-Request':'1','X-Shuttle-Role':this.role},signal:AbortSignal.timeout(30000)});this.checkSession(session);if(!res.ok){let message='Could not download the file.';try{message=(await res.json()).message||message}catch{}throw new Error(message)}const file=await res.blob();this.checkSession(session);return file}
 async upload(path:string,file:File,fields:Record<string,string>={}):Promise<void>{const {url,credentials}=this.apiUrl(path);const data=new FormData();data.append('file',file);for(const [key,value] of Object.entries(fields))data.append(key,value);const session=this.session;const res=await fetch(url,{method:'POST',credentials,headers:{...this.accountHeaders(),'X-Shuttle-Request':'1','X-Shuttle-Role':this.role},body:data,signal:AbortSignal.timeout(60000)});this.checkSession(session);if(!res.ok){let message='Could not upload the file.';try{message=(await res.json()).message||message}catch{}throw new Error(message)}}
 async downloadFile(path:string,filename:string):Promise<void>{const blob=await this.file(path);const url=URL.createObjectURL(blob);const link=document.createElement('a');link.href=url;link.download=filename;document.body.appendChild(link);link.click();link.remove();setTimeout(()=>URL.revokeObjectURL(url),1500)}
 async vehicleReference(year?:number|null,make?:string,model?:string){const params=new URLSearchParams();if(year)params.set('year',String(year));if(make)params.set('make',make);if(model)params.set('model',model);return this.request<VehicleReference>('/vehicle-reference'+(params.toString()?'?'+params.toString():''));}
 clearData(){
  this.session++;
  this.rosterVersion++;
  this.rosterExpires=this.directoryExpires=this.sessionCheck=0;
  this.forceQueued=false;
  this.refreshQueued=false;
  this.refreshing=false;
  this.setAvatar(null);
  this.locations.set([]);this.careVersion++;this.care.set(null);
  this.vehicles.set([]);
  this.error.set('');
  this.success.set('');
  this.online.set(true);
  this.trips.set([]);this.notices.set([]);this.drivers.set([]);this.queuePage.set(null);this.queueRequest={page:0,size:5,status:"active",search:""};this.loaded.set(false)}
 loadAvatar(user:User|null){this.setAvatar(user?localStorage.getItem(this.avatarKey(user)):null)}
 saveAvatar(dataUrl:string){const user=this.user();if(!user)return;localStorage.setItem(this.avatarKey(user),dataUrl);this.setAvatar(dataUrl)}
 removeAvatar(){const user=this.user();if(!user)return;localStorage.removeItem(this.avatarKey(user));this.setAvatar(null)}
 safetyUpdate=signal(0);
 async refresh(background=false){
  this.safetyUpdate.update(n=>n+1);
  const session=this.session;
  if(!this.user())return;if(this.refreshing){this.forceQueued ||= !background;this.refreshQueued=true;return}this.refreshing=true;
  try{
   const page=this.pagePath;
   const dashboard=page==='' || page==='/';
   const needsRoster=dashboard||page==='/earnings'||page==='/shared-rides';
   const rosterVersion=this.rosterVersion;
   const fetchRoster=needsRoster&&(Date.now()>=this.rosterExpires||!background);
   const request=this.queueRequest;
   const params=new URLSearchParams({...request,page:String(request.page),size:String(request.size)});
   const [queue,drivers]=await Promise.all([
    (dashboard||(page==='/profile'&&!this.queuePage()))?this.request<DispatcherQueuePage>('/trips/queue?'+params):null,
    fetchRoster?this.request<User[]>('/drivers?summary=true'):null
   ]);
   this.checkSession(session);
   if(drivers&&rosterVersion===this.rosterVersion){
    this.drivers.set(drivers);

    this.rosterExpires=Date.now()+30000;
   }
   // A live event can queue another refresh without changing the selected filters.
   if(queue&&request===this.queueRequest){
    this.queuePage.set(queue);
    this.trips.set(queue.content);
   }
   if(this.onDirectory&&(!background||Date.now()>=this.directoryExpires)){
    this.directoryExpires=Date.now()+30000;
    this.directoryRefresh.next();
   }
   if(!dashboard&&!fetchRoster&&Date.now()>=this.sessionCheck){
    this.sessionCheck=Date.now()+60000;
    const current=await this.request<User>('/auth/me');
    this.checkSession(session);
    if(current.dispatchAccess!==this.user()?.dispatchAccess)this.user.set(current);
   }
   this.online.set(true);
   this.loaded.set(true);
  }
  catch(e){if(session!==this.session)return;this.online.set(false);if(e instanceof ApiError&&e.status===401)this.error.set('Your session expired. Please sign in again.')}
  finally{
   if(session===this.session){
    this.refreshing=false;
    if(this.refreshQueued){
     const force=this.forceQueued;
     this.forceQueued=false;
     this.refreshQueued=false;
     void this.refresh(!force);
    }
   }
  }
 }
 async setQueueRequest(update:Partial<{page:number;size:number;status:string;search:string}>){this.queueRequest={...this.queueRequest,...update};await this.refresh(true)}
 async load(){this.locations.set(await this.request<Location[]>('/locations'));await this.refresh()}
 async act(work:()=>Promise<unknown>,message='Saved.'):Promise<boolean>{
  if(this.busy())return false;this.busy.set(true);this.error.set('');this.success.set('');
  const signedIn=!!this.user();
  try{await work();if(signedIn&&this.user())await this.refresh();this.success.set(message);return true}catch(e){this.error.set(e instanceof Error?e.message:'Connection failed. Try again.');return false}finally{this.busy.set(false)}
 }
 async enablePush(){
  if(!('serviceWorker' in navigator)||!('PushManager' in window))throw new Error('Push notifications are not supported in this browser. Trip alerts remain available here.');
  if(await Notification.requestPermission()!=='granted')throw new Error('Notifications are blocked. You can enable them in your browser settings.');
  await navigator.serviceWorker.register('/sw.js');const registration=await navigator.serviceWorker.ready;
  const {publicKey}=await this.request<{publicKey:string}>('/push/key');
  const key=Uint8Array.from(atob(publicKey.replace(/-/g,'+').replace(/_/g,'/')),c=>c.charCodeAt(0));
  const subscription=await registration.pushManager.getSubscription()||await registration.pushManager.subscribe({userVisibleOnly:true,applicationServerKey:key});
  await this.request('/push/subscribe','POST',subscription.toJSON());
 }
}
