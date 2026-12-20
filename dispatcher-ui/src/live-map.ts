import {AfterViewInit,Component,ElementRef,HostListener,inject,OnDestroy,ViewChild} from '@angular/core';
import {CommonModule} from '@angular/common';
import * as L from 'leaflet';
import {Api,statusLabel} from './api';
import {I18n,StatusPipe} from './i18n';

interface Driver {id:number;name:string;vehicle:string;status:'ONLINE'|'OFFLINE'|'BREAK';lat:number|null;lng:number|null}
interface Ride {id:number;driverId:number|null;status:string;lat:number|null;lng:number|null;pickupLat:number;pickupLng:number;destinationLat:number;destinationLng:number;pickup:string;destination:string}
interface View {drivers:Driver[];trips:Ride[]}

@Component({selector:'fleet-map',standalone:true,imports:[CommonModule,StatusPipe],styleUrls:['./finance.css'],
 styles:[`
 .layout{display:grid;grid-template-columns:minmax(0,2fr) minmax(260px,1fr);gap:16px}
 .canvas,.list{height:clamp(360px,59vh,730px);border-radius:16px;border:1px solid var(--line)}
 .canvas{isolation:isolate;z-index:0}
 .list{overflow:auto;padding:12px}
 .item{width:100%;display:grid;gap:4px;margin:0 0 8px;text-align:left;overflow-wrap:anywhere}
 small{color:var(--muted);font-weight:500;line-height:1.45}
 .pin{display:inline-block;width:11px;height:11px;background:#0a896a;border-radius:50%;margin-right:6px}
 .busy{background:#346bd5}.start{background:#bb6005}.end{background:#824cc0}.none{background:#85949e}
 .legend{display:flex;flex-wrap:wrap;gap:12px;margin:14px 0;font-size:.86rem}
 h2{margin:12px 0}
 @media(max-width:800px){.layout{grid-template-columns:1fr}.canvas{height:43vh}.list{height:auto;max-height:52vh}}
 `],template:`
 <div class="page-heading"><h1>{{fr?'Carte en direct':'Live map'}}</h1>
 <div class="actions"><button (click)="fit()">{{fr?'Tout afficher':'Fit all'}}</button>
 <button class="accent" (click)="refresh()" [disabled]="busy">{{fr?'Actualiser':'Refresh'}}</button></div></div>
 <p role="alert" *ngIf="error">{{error}}</p>
 <div class="legend">
 <span><i class="pin"></i>{{fr?'Disponible':'Available'}}</span><span><i class="pin busy"></i>{{fr?'En course':'On trip'}}</span>
 <span><i class="pin start"></i>{{fr?'Départ':'Pickup'}}</span><span><i class="pin end"></i>{{fr?'Arrivée':'Drop-off'}}</span>
 <span *ngIf="checked">{{fr?'Mise à jour':'Updated'}} {{checked|date:'mediumTime'}}</span></div>
 <div class="layout">
 <div #canvas class="canvas" role="region" [attr.aria-label]="fr?'Carte des courses':'Ride map'"></div>
 <section class="list">
  <h2>{{fr?'Chauffeurs':'Drivers'}} · {{drivers.length}}</h2>
  <button class="item" *ngFor="let d of drivers" (click)="focus(d)" [disabled]="d.lat==null">
   <span><i class="pin" [class.busy]="onTrip.has(d.id)" [class.none]="d.lat==null||!d.vehicle"></i>{{d.name}}</span>
   <small>{{driverState(d)}} · {{d.vehicle||(fr?'Sans véhicule':'No vehicle')}}</small>
   <small *ngIf="d.lat==null">{{fr?'Aucune position récente':'No recent location'}}</small>
  </button>
  <h2>{{fr?'Courses actives':'Active rides'}} · {{trips.length}}</h2>
  <button class="item" *ngFor="let t of trips" (click)="focusRide(t)">
   <b>#{{t.id}} · {{t.status|status}}</b><small>{{t.pickup}} → {{t.destination}}</small>
   <small>{{names.get(t.driverId||0)||(fr?'À attribuer':'Unassigned')}}</small>
  </button>
 </section>
 </div>
 <p>{{fr?'Les positions de plus de deux minutes sont masquées. Actualisation toutes les 15 secondes.':'Positions older than two minutes are hidden. Updates every 15 seconds.'}}</p>`})
export class LiveMap implements AfterViewInit,OnDestroy {
 @ViewChild('canvas') canvas!:ElementRef;
 private api=inject(Api);private i18n=inject(I18n);
 get fr(){return this.i18n.language()==='fr'}
 private map?:L.Map;private pins=L.featureGroup();private resize?:ResizeObserver;
 private timer?:ReturnType<typeof setInterval>;private initial=true;
 busy=false;error='';checked?:Date;
 drivers:Driver[]=[];trips:Ride[]=[];names=new Map<number,string>();onTrip=new Map<number,Ride>();
 ngAfterViewInit(){
  const el=this.canvas.nativeElement;
  this.map=L.map(el).setView([12.64,-8],12);
  L.tileLayer('https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png',{maxZoom:19,attribution:'&copy; <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a>'}).addTo(this.map);
  this.pins.addTo(this.map);
  this.resize=new ResizeObserver(()=>this.map?.invalidateSize());this.resize.observe(el);
  void this.refresh();this.timer=setInterval(()=>void this.refresh(),15000);
 }
 driverState(d:Driver){
  if(this.onTrip.has(d.id))return this.fr?'En course':'On trip';
  if(!d.vehicle)return this.fr?'Indisponible':'Unavailable';
  return this.fr?'Disponible':'Available';
 }
 private pin(lat:number,lng:number,label:string,color:string,radius=7){
  const tip=document.createElement('span');tip.textContent=label;
  L.circleMarker([lat,lng],{radius,fillColor:color,color:'#fff',weight:2,fillOpacity:1}).bindTooltip(tip).bindPopup(tip.cloneNode(true) as HTMLElement).addTo(this.pins);
 }
 @HostListener('document:visibilitychange')
 async refresh(){
  if(!this.map||this.busy||document.hidden)return;
  this.busy=true;
  try{
   const data=await this.api.request<View>('/live-map');
   if(!this.map)return;
   this.trips=data.trips;this.pins.clearLayers();this.onTrip.clear();
   this.names=new Map(data.drivers.map(d=>[d.id,d.name]));
   for(const t of this.trips){
    if(t.driverId&&t.status!=='ASSIGNED'&&!this.onTrip.has(t.driverId))this.onTrip.set(t.driverId,t);
    this.pin(t.pickupLat,t.pickupLng,'#'+t.id+' · '+t.pickup,'#bb6005');
    this.pin(t.destinationLat,t.destinationLng,'#'+t.id+' · '+t.destination,'#824cc0');
   }
   this.drivers=data.drivers.filter(d=>d.status==='ONLINE'||this.onTrip.has(d.id));
   for(const d of this.drivers){
    const t=this.onTrip.get(d.id);
    if(t?.lat!=null){d.lat=t.lat;d.lng=t.lng}
    if(d.lat!=null&&d.lng!=null)this.pin(d.lat,d.lng,d.name+' · '+this.driverState(d),t?'#346bd5':d.vehicle?'#0a896a':'#85949e',10);
   }
   if(this.initial&&this.pins.getLayers().length){this.fit();this.initial=false}
   this.checked=new Date();this.error='';
  }catch(e){
   this.error=(e as Error).message;this.pins.clearLayers();this.drivers=[];this.trips=[];this.checked=undefined;
  }finally{this.busy=false}
 }
 fit(){if(this.pins.getLayers().length)this.map?.fitBounds(this.pins.getBounds(),{padding:[26,26],maxZoom:15})}
 focus(d:Driver){if(d.lat!=null&&d.lng!=null)this.map?.setView([d.lat,d.lng],16)}
 focusRide(t:Ride){this.map?.fitBounds([[t.pickupLat,t.pickupLng],[t.destinationLat,t.destinationLng]],{padding:[22,22],maxZoom:16})}
 ngOnDestroy(){clearInterval(this.timer);this.resize?.disconnect();this.map?.remove();this.map=undefined}
}
