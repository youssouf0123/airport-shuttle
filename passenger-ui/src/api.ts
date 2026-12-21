import {Capacitor} from '@capacitor/core';
import {Share} from '@capacitor/share';
import {Filesystem,Directory} from '@capacitor/filesystem';
import { untracked, Injectable, InjectionToken, inject, signal, effect } from '@angular/core';
export const ROLE = new InjectionToken<string>('role');
export interface User { id:number;name:string;email:string;phone:string|null;role:string;vehicle:string;vehicleId:number|null;vehicleLabel:string|null;seats:number;luggageCapacity:number }
export interface Vehicle { id:number;year:number;make:string;model:string;color:string;doors:string;seatbelts:number;wheelchairRamp:boolean;licensePlate:string|null;vin:string|null;engineType:string|null;mileage:number|null;active:boolean;driverId:number|null;driverName:string|null;driverPhone:string|null }
export interface VehicleReference { years:number[];makes:string[];models:string[];engineTypes:string[] }
export interface Location {id:number;name:string;detail:string;lat:number;lng:number;airport:boolean}
export interface PlaceSuggestion {name:string;detail:string;lat:number;lng:number;airport:boolean}
export interface Trip {paymentMethod?:string|null;cashDueXof?:number|null;id:number;passengerId:number;passengerName:string;driverId:number|null;sharedGroupId:number|null;driverName:string|null;vehicle:string|null;pickup:Location;destination:Location;via:Location|null;viaArrived:boolean;viaCompleted:boolean;flight:string;pickupAt:string;passengers:number;bags:number;notes:string;dispatchNotes:string;status:string;rideType:string;fareCents:number;distanceKm:number|null;fareRateCentsPerKm:number;fareDiscountPercent:number;usdToXof:number;fareXof:number;balanceXof?:number|null;version:number;driverLat:number|null;driverLng:number|null;locationAt:string|null;etaMinutes:number|null;arrivedAt:string|null;waitSeconds:number|null;cancellationReason:string|null;noShowAvailableAt:string|null;passengerPhone:string|null;driverPhone:string|null;driverEmail:string|null;createdAt:string;updatedAt:string}
export interface FareQuote {distanceKm:number;usdCents:number;xofAmount:number;usdToXof:number;rateSource:string;rateFetchedAt:string|null;ratePerKmCents:number;discountPercent:number}
export interface Notice {id:number;tripId:number;message:string;createdAt:string;readAt:string|null}
export interface TripEvent {id:number;status:string;detail:string;createdAt:string;actor:string}
export interface HistoryTrip {trip:Trip;passengerEmail:string;passengerPhone:string|null;driverEmail:string|null;driverPhone:string|null;driverAddress?:string|null;ratingScore:number|null;ratingComment:string|null}
export interface HistoryPage {content:HistoryTrip[];page:number;size:number;totalElements:number;totalPages:number}
export const isActive=(t:Trip)=>!['COMPLETED','CANCELLED'].includes(t.status);
export const statusLabel=(s:string)=>({REQUESTED:'Awaiting dispatch',ASSIGNED:'Awaiting driver',ACCEPTED:'Driver confirmed',EN_ROUTE:'On the way',ARRIVING:'Arriving',BOARDING:'Boarding',IN_TRANSIT:'On board',COMPLETED:'Completed',CANCELLED:'Cancelled'}[s]||s);
export class ApiError extends Error {constructor(message:string,public status:number){super(message)}}
@Injectable({providedIn:'root'})
export class Api {
 role=inject(ROLE);user=signal<User|null>(null);avatar=signal<string|null>(null);trips=signal<Trip[]>([]);locations=signal<Location[]>([]);drivers=signal<User[]>([]);vehicles=signal<Vehicle[]>([]);notices=signal<Notice[]>([]);
 error=signal('');success=signal('');busy=signal(false);online=signal(true);loaded=signal(false);private refreshing=false;private refreshQueued=false;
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
 constructor(){effect(()=>{const user=this.user();this.setAvatar(user?localStorage.getItem(this.avatarKey(user)):null)})}
 async request<T>(path:string,method='GET',body?:unknown,cancel?:AbortSignal):Promise<T>{
  const apiBase=String((globalThis as any).__AIRPORT_API_BASE__||'').replace(/\/$/,'');
  const timeout=AbortSignal.timeout(15000);
  const signal=cancel&&AbortSignal.any?AbortSignal.any([cancel,timeout]):timeout;
  const session=this.session;const res=await fetch(apiBase+'/api'+path,{method,credentials:apiBase?'include':'same-origin',headers:{...this.accountHeaders(),'Content-Type':'application/json','X-Shuttle-Request':'1','X-Shuttle-Role':this.role},body:body===undefined?undefined:JSON.stringify(body),signal});
  this.checkSession(session);if(!res.ok){let message='Request failed. Please try again.';try{message=(await res.json()).message||message}catch{}this.checkSession(session);if(res.status===401&&this.user()){this.user.set(null);this.clearData();this.error.set(message)}throw new ApiError(message,res.status)}
  const text=await res.text();this.checkSession(session);return (text?JSON.parse(text):null) as T;
 }
 async file(path:string):Promise<Blob>{const apiBase=String((globalThis as any).__AIRPORT_API_BASE__||'').replace(/\/$/,'');const session=this.session;const res=await fetch(apiBase+'/api'+path,{credentials:apiBase?'include':'same-origin',headers:{...this.accountHeaders(),'X-Shuttle-Request':'1','X-Shuttle-Role':this.role},signal:AbortSignal.timeout(15000)});this.checkSession(session);if(!res.ok){let message='Could not load the profile photo.';try{message=(await res.json()).message||message}catch{}throw new ApiError(message,res.status)}const file=await res.blob();this.checkSession(session);return file}
 async upload(path:string,file:File):Promise<void>{const apiBase=String((globalThis as any).__AIRPORT_API_BASE__||'').replace(/\/$/,'');const data=new FormData();data.append('file',file);const session=this.session;const res=await fetch(apiBase+'/api'+path,{method:'PUT',credentials:apiBase?'include':'same-origin',headers:{...this.accountHeaders(),'X-Shuttle-Request':'1','X-Shuttle-Role':this.role},body:data,signal:AbortSignal.timeout(30000)});this.checkSession(session);if(!res.ok){let message='Could not save the profile photo.';try{message=(await res.json()).message||message}catch{}throw new ApiError(message,res.status)}}
 async download(path:string,filename:string):Promise<void>{
  const apiBase=String((globalThis as any).__AIRPORT_API_BASE__||'').replace(/\/$/,'');
  const session=this.session;const res=await fetch(apiBase+'/api'+path,{credentials:apiBase?'include':'same-origin',headers:{...this.accountHeaders(),'X-Shuttle-Request':'1','X-Shuttle-Role':this.role},signal:AbortSignal.timeout(20000)});
  this.checkSession(session);if(!res.ok){let message='Could not download the receipt.';try{message=(await res.json()).message||message}catch{}throw new ApiError(message,res.status)}
  const receipt=await res.blob();this.checkSession(session);
  if(Capacitor.isNativePlatform()){
   const data=await new Promise<string>((resolve,reject)=>{
    const reader=new FileReader();reader.onload=()=>resolve(String(reader.result).split(',')[1]);
    reader.onerror=()=>reject(reader.error);reader.readAsDataURL(receipt);
   });
   this.checkSession(session);
   const path=filename.replace(/[^a-zA-Z0-9._-]/g,'_');
   const directory=Directory.Cache;
   const {uri}=await Filesystem.writeFile({path,directory,data});
   await Share.share({files:[uri],title:filename});
   return;
  }
  const url=URL.createObjectURL(receipt);const link=document.createElement('a');link.href=url;link.download=filename;document.body.appendChild(link);link.click();link.remove();setTimeout(()=>URL.revokeObjectURL(url),1000);
 }
 async vehicleReference(year?:number|null,make?:string,model?:string){const params=new URLSearchParams();if(year)params.set('year',String(year));if(make)params.set('make',make);if(model)params.set('model',model);return this.request<VehicleReference>('/vehicle-reference'+(params.toString()?'?'+params.toString():''));}
 clearData(){
  this.session++;
  this.refreshQueued=false;
  this.refreshing=false;
  this.setAvatar(null);
  this.locations.set([]);
  this.vehicles.set([]);
  this.error.set('');
  this.success.set('');
  this.online.set(true);
  this.trips.set([]);this.notices.set([]);this.drivers.set([]);this.loaded.set(false)}
 loadAvatar(user:User|null){this.setAvatar(user?localStorage.getItem(this.avatarKey(user)):null)}
 saveAvatar(dataUrl:string){const user=this.user();if(!user)return;localStorage.setItem(this.avatarKey(user),dataUrl);this.setAvatar(dataUrl)}
 async removeAvatar(){const user=this.user();if(!user)return;await this.request('/auth/profile/photo','DELETE');localStorage.removeItem(this.avatarKey(user));this.setAvatar(null)}
 async refresh(){
  const session=this.session;
  if(!this.user())return;if(this.refreshing){this.refreshQueued=true;return}this.refreshing=true;
  try{
   const live=await this.request<{trips:Trip[];notices:Notice[]}>('/trips/passenger-live');
   this.checkSession(session);
   this.trips.set(live.trips);
   this.notices.set(live.notices);
   this.online.set(true);
   this.loaded.set(true);
  }
  catch(e){if(session!==this.session)return;this.online.set(false);if(e instanceof ApiError&&e.status===401)this.error.set('Your session expired. Please sign in again.')}
  finally{
   if(session===this.session){
    this.refreshing=false;
    if(this.refreshQueued){this.refreshQueued=false;void this.refresh()}
   }
  }
 }
 async load(){this.locations.set(await this.request<Location[]>('/locations'));await this.refresh();await this.loadSharedAvatar()}
 private async loadSharedAvatar(){const session=this.session;const user=this.user();if(!user)return;try{const blob=await this.file('/auth/profile/photo');this.checkSession(session);this.setAvatar(URL.createObjectURL(blob))}catch(e){if(session!==this.session||!(e instanceof ApiError)||e.status!==404)return;const local=localStorage.getItem(this.avatarKey(user));if(!local)return;try{const blob=await fetch(local).then(r=>r.blob());this.checkSession(session);await this.upload('/auth/profile/photo',new File([blob],`profile-${user.id}.image`,{type:blob.type}));this.setAvatar(local)}catch{}}}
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
