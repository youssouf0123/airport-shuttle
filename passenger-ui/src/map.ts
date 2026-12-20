import { NgZone, Component, ElementRef, ViewChild, Input, AfterViewInit, OnChanges, OnDestroy, signal, inject } from '@angular/core';
import { CommonModule } from '@angular/common';
import * as L from 'leaflet';
import { Trip, Location, Api } from './api';
const MAX_ROAD_ROUTE_DISTANCE_KM=1500;
function distanceKm(a:{lat:number;lng:number},b:{lat:number;lng:number}){const toRad=(v:number)=>v*Math.PI/180,lat1=toRad(a.lat),lat2=toRad(b.lat),dLat=lat2-lat1,dLng=toRad(b.lng-a.lng);const h=Math.sin(dLat/2)**2+Math.cos(lat1)*Math.cos(lat2)*Math.sin(dLng/2)**2;return 6371*2*Math.atan2(Math.sqrt(h),Math.sqrt(1-h))}
@Component({selector:'trip-map',standalone:true,imports:[CommonModule],template:`<div class="map-wrap"><div #canvas class="map-canvas" role="img" aria-label="Pickup, destination and live shuttle location"></div><div class="map-caption">{{caption()}}</div><div class="map-legend"><span><b class="legend-p">P</b> Pickup</span><span><b class="legend-d">D</b> Destination</span><span *ngIf="trip?.driverLat != null"><b class="legend-s">🚐</b> Shuttle</span></div></div>`})
export class TripMap implements AfterViewInit,OnChanges,OnDestroy {
 api=inject(Api);
 private zone=inject(NgZone);
 private marker?:L.Marker;
 private lastRouteTime=0;
 private lastRouteStart?:{lat:number;lng:number};
 private routeKey='';
 private retry?:ReturnType<typeof setTimeout>;
 @ViewChild('canvas') canvas!:ElementRef;@Input() trip:Trip|null=null;@Input() pickup:Location|null=null;@Input() destination:Location|null=null;
 caption=signal('');private map?:L.Map;private layer?:L.LayerGroup;private abort?:AbortController;private signature='';private selected='';private resize?:ResizeObserver;private animation?:number;private lastVehicle?:{lat:number;lng:number};private lastTripId?:number;
 ngAfterViewInit(){this.map=L.map(this.canvas.nativeElement,{zoomControl:true}).setView([12.64,-8.00],12);L.tileLayer('https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png',{attribution:'&copy; <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a>',maxZoom:19}).addTo(this.map);this.layer=L.layerGroup().addTo(this.map);this.resize=new ResizeObserver(()=>this.map?.invalidateSize());this.resize.observe(this.canvas.nativeElement);this.draw()}
 ngOnChanges(){this.draw()}
 private async draw(){
  if(!this.map||!this.layer)return;
  const p=this.trip?.pickup||this.pickup,d=this.trip?.destination||this.destination;
  const t=this.trip;
  const vehicle=t?.driverLat!=null&&t?.driverLng!=null?{lat:t.driverLat,lng:t.driverLng}:null;
  const key=JSON.stringify([t?.id,p?.id,d?.id,t?.via?.id,t?.viaCompleted,t?.status,!!vehicle]);
  const signature=JSON.stringify([key,vehicle]);
  if(signature===this.signature&&(!vehicle||(vehicle.lat===this.lastVehicle?.lat&&vehicle.lng===this.lastVehicle?.lng)))return;
  if(vehicle&&this.marker&&key===this.routeKey&&this.lastRouteStart&&
      Date.now()-this.lastRouteTime<30000&&distanceKm(vehicle,this.lastRouteStart)<0.1){
   this.move(this.marker,this.lastVehicle||vehicle,vehicle);
   this.lastVehicle=vehicle;
   return;
  }
  clearTimeout(this.retry);
  this.routeKey=key;
  this.lastRouteTime=Date.now();
  this.lastRouteStart=vehicle||undefined;
  this.signature=signature;
  this.abort?.abort();
  this.abort=new AbortController();
  if(this.animation)cancelAnimationFrame(this.animation);
  this.layer.clearLayers();
  this.marker=undefined;
  if(this.lastTripId!==t?.id){this.lastTripId=t?.id;this.lastVehicle=undefined}
  const points:L.LatLngTuple[]=[];
  const marker=(loc:{lat:number;lng:number},label:string,title:string)=>{points.push([loc.lat,loc.lng]);const el=document.createElement('span');el.textContent=title;L.marker([loc.lat,loc.lng],{icon:L.divIcon({className:'map-pin pin-'+label,html:label,iconSize:[30,30],iconAnchor:[15,30]}),title}).bindPopup(el).addTo(this.layer!)};
  if(p)marker(p,'P',p.name);if(d)marker(d,'D',d.name);if(t?.via)marker(t.via,'V',t.via.name);
  if(vehicle){
   points.push([vehicle.lat,vehicle.lng]);const from=this.lastVehicle||vehicle;
   const vehicleMarker=L.marker([from.lat,from.lng],{icon:L.divIcon({className:'vehicle-icon',html:'<span class="vehicle-marker" aria-label="Live shuttle">🚐</span>',iconSize:[42,42],iconAnchor:[21,21]}),title:t?.vehicle||'Shuttle'}).addTo(this.layer);
   this.marker=vehicleMarker;this.move(vehicleMarker,from,vehicle);this.lastVehicle=vehicle;
  }else this.lastVehicle=undefined;
  const selected=`${t?.id}-${p?.id}-${d?.id}-${t?.via?.id}-${t?.viaCompleted}`;if(points.length&&selected!==this.selected){this.map.fitBounds(L.latLngBounds(points),{padding:[45,45],maxZoom:14});this.selected=selected}
  if(!p||!d){this.caption.set('Bamako / BKO');return}
  const approach=vehicle&&['EN_ROUTE','ARRIVING','BOARDING'].includes(t?.status||'');
  const route=approach?[vehicle!,p]:[vehicle&&t?.status==='IN_TRANSIT'?vehicle:p,...(t?.via&&!t?.viaCompleted?[t.via]:[]),d];
  if(route.some((point,index)=>index>0&&distanceKm(route[index-1],point)>MAX_ROAD_ROUTE_DISTANCE_KM)){this.caption.set('Road route unavailable at this distance. Trip and shuttle locations are shown.');return}
  this.caption.set('Finding road route...');
  try{const data=await this.api.request<{coordinates:number[][];distanceMeters:number;durationSeconds:number}>('/route','POST',{coordinates:route.map(x=>[x.lng,x.lat])},this.abort.signal);if(this.signature!==signature)return;L.polyline(data.coordinates.map(c=>[c[1],c[0]]),{color:'#087c66',weight:5,opacity:.85}).addTo(this.layer);this.caption.set(`${(data.distanceMeters/1000).toFixed(1)} km · ${Math.ceil(data.durationSeconds/60)} min road estimate${approach?' to pickup':''}`)}catch{if(this.signature===signature){
    this.caption.set('Road route unavailable. Pickup and destination are shown.');
    this.retry=setTimeout(()=>{this.signature='';this.routeKey='';void this.draw()},60000);
   }}
 }
 private move(marker:L.Marker,from:{lat:number;lng:number},to:{lat:number;lng:number}){
  this.zone.runOutsideAngular(()=>this.animateVehicle(marker,from,to));
 }
 private animateVehicle(marker:L.Marker,from:{lat:number;lng:number},to:{lat:number;lng:number}){if(this.animation)cancelAnimationFrame(this.animation);if(from.lat===to.lat&&from.lng===to.lng)return;const started=performance.now(),duration=700;const step=(now:number)=>{const progress=Math.min(1,(now-started)/duration);const ease=progress<.5?2*progress*progress:1-Math.pow(-2*progress+2,2)/2;marker.setLatLng([from.lat+(to.lat-from.lat)*ease,from.lng+(to.lng-from.lng)*ease]);if(progress<1)this.animation=requestAnimationFrame(step)};this.animation=requestAnimationFrame(step)}
 ngOnDestroy(){this.signature="";clearTimeout(this.retry);this.abort?.abort();if(this.animation)cancelAnimationFrame(this.animation);this.resize?.disconnect();this.map?.remove()}
}
