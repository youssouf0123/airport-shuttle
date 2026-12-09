import { Injectable, InjectionToken, inject, signal, effect } from '@angular/core';
export const ROLE = new InjectionToken<string>('role');
export interface User { id:number;name:string;email:string;phone:string|null;address?:string|null;role:string;vehicle:string;vehicleId:number|null;vehicleLabel:string|null;active:boolean;averageRating:number|null;ratingCount:number;seats:number;luggageCapacity:number;hasLicenseDocument?:boolean;licenseFileName?:string|null;licenseContentType?:string|null }
export interface Vehicle { id:number;year:number;make:string;model:string;color:string;doors:string;seatbelts:number;wheelchairRamp:boolean;licensePlate:string|null;vin:string|null;engineType:string|null;mileage:number|null;active:boolean;driverId:number|null;driverName:string|null;driverPhone:string|null;driverEmail?:string|null }
export interface VehicleReference { years:number[];makes:string[];models:string[];engineTypes:string[] }
export interface Location {id:number;name:string;detail:string;lat:number;lng:number;airport:boolean}
export interface PlaceSuggestion {name:string;detail:string;lat:number;lng:number;airport:boolean}
export interface Trip {id:number;passengerId:number;passengerName:string;driverId:number|null;sharedGroupId:number|null;driverName:string|null;vehicle:string|null;pickup:Location;destination:Location;via:Location|null;flight:string;pickupAt:string;passengers:number;bags:number;notes:string;dispatchNotes:string;status:string;rideType:string;fareCents:number;distanceKm:number|null;fareRateCentsPerKm:number;usdToXof:number;fareXof:number;balanceXof?:number|null;version:number;driverLat:number|null;driverLng:number|null;locationAt:string|null;etaMinutes:number|null;arrivedAt:string|null;waitSeconds:number|null;cancellationReason:string|null;passengerPhone:string|null;driverPhone:string|null;driverEmail:string|null;createdAt:string;updatedAt:string}
export interface AssignmentOption {driverId:number;driverName:string;vehicle:string|null;available:boolean;capacityAvailable:boolean;vehicleCapacity:number;passengersNeeded:number;conflictCount:number;nextConflictAt:string|null}
export interface Notice {id:number;tripId:number;message:string;createdAt:string;readAt:string|null}
export interface TripEvent {id:number;status:string;detail:string;createdAt:string;actor:string}
export interface HistoryTrip {trip:Trip;passengerEmail:string;passengerPhone:string|null;passengerAddress?:string|null;driverEmail:string|null;driverPhone:string|null;driverAddress:string|null;ratingScore:number|null;ratingComment:string|null}
export interface HistoryPage {content:HistoryTrip[];page:number;size:number;totalElements:number;totalPages:number}
export interface DispatcherQueuePage {content:Trip[];page:number;size:number;totalElements:number;totalPages:number;pendingCount:number;activeCount:number;completedTodayCount:number;attentionReasons?:Record<number,string>}
export const isActive=(t:Trip)=>!['COMPLETED','CANCELLED'].includes(t.status);
export const statusLabel=(s:string)=>({REQUESTED:'Awaiting dispatch',ASSIGNED:'Awaiting driver',ACCEPTED:'Driver confirmed',EN_ROUTE:'On the way',ARRIVING:'Arriving',BOARDING:'Boarding',IN_TRANSIT:'On board',COMPLETED:'Completed',CANCELLED:'Cancelled'}[s]||s);
export class ApiError extends Error {constructor(message:string,public status:number){super(message)}}
@Injectable({providedIn:'root'})
export class Api {
 role=inject(ROLE);user=signal<User|null>(null);avatar=signal<string|null>(null);trips=signal<Trip[]>([]);locations=signal<Location[]>([]);drivers=signal<User[]>([]);vehicles=signal<Vehicle[]>([]);notices=signal<Notice[]>([]);
 error=signal('');success=signal('');busy=signal(false);online=signal(true);loaded=signal(false);queuePage=signal<DispatcherQueuePage|null>(null);queueRequest={page:0,size:5,status:'active',search:''};private refreshing=false;private refreshQueued=false;
 private avatarKey(user:User){return `airport-shuttle-avatar:${this.role.toLowerCase()}:${user.id}`}
 constructor(){effect(()=>{const user=this.user();this.avatar.set(user?localStorage.getItem(this.avatarKey(user)):null)})}
 async request<T>(path:string,method='GET',body?:unknown):Promise<T>{
  const apiBase=String((globalThis as any).__AIRPORT_API_BASE__||'').replace(/\/$/,'');
  const res=await fetch(apiBase+'/api'+path,{method,credentials:apiBase?'include':'same-origin',headers:{'Content-Type':'application/json','X-Shuttle-Request':'1','X-Shuttle-Role':this.role},body:body===undefined?undefined:JSON.stringify(body),signal:AbortSignal.timeout(15000)});
  if(!res.ok){let message='Request failed. Please try again.';try{message=(await res.json()).message||message}catch{}if(res.status===401&&this.user()){this.user.set(null);this.clearData()}throw new ApiError(message,res.status)}
  const text=await res.text();return (text?JSON.parse(text):null) as T;
 }
 private apiUrl(path:string){const apiBase=String((globalThis as any).__AIRPORT_API_BASE__||'').replace(/\/$/,'');return {url:apiBase+'/api'+path,credentials:apiBase?'include' as RequestCredentials:'same-origin' as RequestCredentials}}
 async file(path:string):Promise<Blob>{const {url,credentials}=this.apiUrl(path);const res=await fetch(url,{credentials,headers:{'X-Shuttle-Request':'1','X-Shuttle-Role':this.role},signal:AbortSignal.timeout(30000)});if(!res.ok){let message='Could not download the file.';try{message=(await res.json()).message||message}catch{}throw new Error(message)}return res.blob()}
 async upload(path:string,file:File):Promise<void>{const {url,credentials}=this.apiUrl(path);const data=new FormData();data.append('file',file);const res=await fetch(url,{method:'POST',credentials,headers:{'X-Shuttle-Request':'1','X-Shuttle-Role':this.role},body:data,signal:AbortSignal.timeout(60000)});if(!res.ok){let message='Could not upload the file.';try{message=(await res.json()).message||message}catch{}throw new Error(message)}}
 async downloadFile(path:string,filename:string):Promise<void>{const blob=await this.file(path);const url=URL.createObjectURL(blob);const link=document.createElement('a');link.href=url;link.download=filename;document.body.appendChild(link);link.click();link.remove();setTimeout(()=>URL.revokeObjectURL(url),1500)}
 async vehicleReference(year?:number|null,make?:string,model?:string){const params=new URLSearchParams();if(year)params.set('year',String(year));if(make)params.set('make',make);if(model)params.set('model',model);return this.request<VehicleReference>('/vehicle-reference'+(params.toString()?'?'+params.toString():''));}
 clearData(){this.trips.set([]);this.notices.set([]);this.drivers.set([]);this.queuePage.set(null);this.loaded.set(false)}
 loadAvatar(user:User|null){this.avatar.set(user?localStorage.getItem(this.avatarKey(user)):null)}
 saveAvatar(dataUrl:string){const user=this.user();if(!user)return;localStorage.setItem(this.avatarKey(user),dataUrl);this.avatar.set(dataUrl)}
 removeAvatar(){const user=this.user();if(!user)return;localStorage.removeItem(this.avatarKey(user));this.avatar.set(null)}
 async refresh(){
  if(!this.user())return;if(this.refreshing){this.refreshQueued=true;return}this.refreshing=true;
  try{const queueParams=new URLSearchParams({page:String(this.queueRequest.page),size:String(this.queueRequest.size),status:this.queueRequest.status,search:this.queueRequest.search});const tripsRequest=this.role==='DISPATCHER'?this.request<DispatcherQueuePage>('/trips/queue?'+queueParams.toString()):this.request<Trip[]>('/trips');const [tripResult,notices,drivers,vehicles]=await Promise.all([tripsRequest,this.request<Notice[]>('/notifications'),this.role==='DISPATCHER'?this.request<User[]>('/drivers'):Promise.resolve(this.drivers()),this.role==='DISPATCHER'?this.request<Vehicle[]>('/vehicles'):Promise.resolve(this.vehicles())]);if(this.user()){const trips=Array.isArray(tripResult)?tripResult:tripResult.content;this.trips.set(trips);if(!Array.isArray(tripResult))this.queuePage.set(tripResult);this.notices.set(notices);this.drivers.set(drivers);this.vehicles.set(vehicles);this.online.set(true);this.loaded.set(true)}}
  catch(e){this.online.set(false);if(e instanceof ApiError&&e.status===401)this.error.set('Your session expired. Please sign in again.')}
  finally{this.refreshing=false;if(this.refreshQueued){this.refreshQueued=false;void this.refresh()}}
 }
 async setQueueRequest(update:Partial<{page:number;size:number;status:string;search:string}>){Object.assign(this.queueRequest,update);await this.refresh()}
 async load(){this.locations.set(await this.request<Location[]>('/locations'));if(this.role==='DISPATCHER')this.drivers.set(await this.request<User[]>('/drivers'));await this.refresh()}
 async act(work:()=>Promise<unknown>,message='Saved.'):Promise<boolean>{
  if(this.busy())return false;this.busy.set(true);this.error.set('');this.success.set('');
  try{await work();await this.refresh();this.success.set(message);return true}catch(e){this.error.set(e instanceof Error?e.message:'Connection failed. Try again.');return false}finally{this.busy.set(false)}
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
