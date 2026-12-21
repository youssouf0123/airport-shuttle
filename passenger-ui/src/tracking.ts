import {Component,ViewChild,ElementRef} from '@angular/core';
import {CommonModule} from '@angular/common';
import * as L from 'leaflet';

interface Snapshot{
 driver:string;plate:string;vehicle:string;status:string;pickup:string;stop?:string;destination:string;
 lat:number|null;lng:number|null;locatedAt?:string;eta?:number;
}
@Component({selector:'app-root',standalone:true,imports:[CommonModule],template:`
 <main>
  <header><strong>Airport Shuttle</strong><button (click)="fr=!fr">{{fr?'English':'Français'}}</button></header>
  <h1>{{fr?'Suivi de course':'Shared ride tracking'}}</h1>
  <p role="status" *ngIf="!ride">{{ended?(fr?'Ce lien n’est plus actif.':'This link is no longer active.'):offline?(fr?'Connexion perdue. Reconnexion…':'Connection lost. Reconnecting…'):(fr?'Chargement…':'Loading…')}}</p>
  <div #canvas class="locator" [hidden]="ride?.lat==null" [attr.aria-label]="fr?'Position du véhicule':'Vehicle location'"></div>
  <ng-container *ngIf="ride as r">
   <p class="fresh" *ngIf="r.lat!=null;else noGps">{{fr?'Position du véhicule à':'Vehicle location at'}} {{r.locatedAt|date:'mediumTime'}} · {{r.lat|number:'1.4-5'}}, {{r.lng|number:'1.4-5'}}</p>
   <ng-template #noGps><p>{{fr?'Position indisponible pour le moment.':'No recent vehicle location available.'}}</p></ng-template>
   <section><div class="person"><img *ngIf="photo;else avatar" [src]="photo" [alt]="r.driver"><ng-template #avatar><b>{{r.driver.slice(0,1)}}</b></ng-template>
    <div><h2>{{r.driver}}</h2>{{r.vehicle}} <strong>{{r.plate}}</strong></div>
   </div></section>
   <section><strong>{{labels[r.status][fr?1:0]}}</strong><strong *ngIf="r.eta!=null && r.lat!=null"> · {{fr?'Arrivée estimée':'ETA'}} {{r.eta}} min</strong>
    <div class="point"><small>{{fr?'Départ':'Pickup'}}</small>{{r.pickup}}</div>
    <div class="point" *ngIf="r.stop"><small>{{fr?'Arrêt':'Stop'}}</small>{{r.stop}}</div>
    <div class="point"><small>Destination</small>{{r.destination}}</div>
   </section>
   <small>{{fr?'Lien privé. Ne le transférez pas.':'Private link. Please do not forward.'}}</small>
  </ng-container>
 </main>`,styles:[`
 :host{display:block;position:fixed;inset:0;overflow:auto;background:#f0f5f3;color:#13342f}
 main{max-width:680px;margin:auto;padding:24px 18px 44px;overflow-wrap:anywhere}
 header,.person{display:flex;align-items:center;gap:14px}
 header{justify-content:space-between;color:#086651}
 button{padding:10px 14px;border:1px solid #accdc1;border-radius:22px;background:white;color:inherit}
 h1{font-size:26px;margin:24px 0 16px;font-weight:700}
 .locator{height:clamp(215px,35dvh,370px);border-radius:20px}
 section{background:white;padding:18px;border:1px solid #d6e6df;border-radius:18px;margin:14px 0;line-height:1.55}
 .person b,img{display:grid;place-items:center;width:64px;height:64px;flex:none;object-fit:cover;border-radius:50%;background:#d4efe6;font-size:24px}
 h2{font-size:18px;font-weight:700;margin:0 0 4px}
 .point{margin-top:14px;border-left:3px solid #108064;padding-left:14px}
 small,.fresh{display:block;color:#42665f;font-size:13px}
 `]})
export class Tracking {
 @ViewChild('canvas') canvas!:ElementRef<HTMLElement>;
 fr=navigator.language.startsWith('fr');
 labels:Record<string,string[]>={ACCEPTED:['Driver confirmed','Chauffeur confirmé'],EN_ROUTE:['On the way to pickup','En route vers le départ'],ARRIVING:['At pickup','Au point de départ'],BOARDING:['Boarding','Embarquement'],IN_TRANSIT:['In transit','En trajet']};
 private token=location.hash.slice(7);
 private map?:L.Map;
 private marker?:L.CircleMarker;
 private timer?:ReturnType<typeof setTimeout>;
 private stopped=false;
 private loadedPhoto=false;
 photo='';ride?:Snapshot;ended=false;offline=false;
 ngAfterViewInit(){void this.load()}
 private request(path:string){
  const base=String((globalThis as any).__AIRPORT_API_BASE__||'').replace(/\/$/,'');
  return fetch(base+'/api/safety/track'+path,{method:'POST',credentials:'omit',cache:'no-store',referrerPolicy:'no-referrer',
    headers:{'Content-Type':'application/json','X-Shuttle-Request':'1'},body:JSON.stringify({token:this.token}),signal:AbortSignal.timeout(8000)});
 }
 private async load(){
  try{
   const res=await this.request('');
   if(this.stopped)return;
   if(res.status===404||res.status===400){this.ended=true;this.clear();return}
   if(!res.ok)throw Error();
   const data:Snapshot=await res.json();
   if(this.stopped)return;
   this.ride=data;this.offline=false;
   if(!this.loadedPhoto){this.loadedPhoto=true;void this.loadPhoto()}
   if(data.lat!=null&&data.lng!=null){
    const point:L.LatLngTuple=[data.lat,data.lng];
    this.canvas.nativeElement.hidden=false;
    if(!this.map){
     this.map=L.map(this.canvas.nativeElement).setView(point,15);
     L.tileLayer('https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png',{attribution:'© OpenStreetMap contributors',referrerPolicy:'no-referrer'}).addTo(this.map);
     this.marker=L.circleMarker(point,{radius:10,color:'#fff',weight:4,fillColor:'#077859',fillOpacity:1}).addTo(this.map);
    }else{this.map.invalidateSize();this.marker?.setLatLng(point);this.map.panTo(point)}
   }else{this.map?.remove();this.map=undefined}
  }catch{this.clear();this.offline=true}
  finally{if(!this.stopped&&!this.ended)this.timer=setTimeout(()=>this.load(),8000)}
 }
 private async loadPhoto(){
  try{
   const res=await this.request('/photo');
   if(res.status!==200)return;
   const blob=await res.blob();
   if(!this.stopped&&this.ride&&!this.photo)this.photo=URL.createObjectURL(blob);
  }catch{this.loadedPhoto=false}
 }
 private clear(){this.ride=undefined;this.map?.remove();this.map=undefined;if(this.photo)URL.revokeObjectURL(this.photo);this.photo='';this.loadedPhoto=false}
 ngOnDestroy(){this.stopped=true;clearTimeout(this.timer);this.clear()}
}
