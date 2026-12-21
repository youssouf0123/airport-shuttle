import {Component,inject,signal,effect} from '@angular/core';
import {CommonModule} from '@angular/common';
import {Api} from './api';
import {I18n} from './i18n';

type Incident={id:number;tripId:number;createdAt:string;reporter:string;role:string;phone:string;vehicle:string;pickup:string;destination:string;
 lat:number|null;lng:number|null;liveLat:number|null;liveLng:number|null;locatedAt:string;responder?:string;acknowledged?:string};
@Component({selector:'incident-alerts',standalone:true,imports:[CommonModule],template:`
 <aside *ngIf="alerts().length||error" aria-label="SOS">
  <p *ngIf="error" role="alert">{{error}}</p>
  <article *ngFor="let a of alerts();trackBy:key">
   <strong role="alert">SOS · AS-{{a.tripId}} · {{a.createdAt|date:'short'}} · {{a.reporter}} ({{a.role==='DRIVER'?(fr?'Chauffeur':'Driver'):(fr?'Passager':'Passenger')}})</strong>
   <p>{{a.vehicle}} · {{a.pickup}} → {{a.destination}}</p>
   <p *ngIf="a.liveLat==null">{{a.lat==null?(fr?'Position indisponible':'Location unavailable'):(fr?'Dernière position à ':'Last location at ')+(a.locatedAt|date:'mediumTime')}}</p>
   <p *ngIf="a.responder">{{fr?'Pris en charge par':'Acknowledged by'}} {{a.responder}}</p>
   <div>
    <a *ngIf="a.phone" [href]="'tel:'+a.phone">{{fr?'Appeler':'Call'}} {{a.phone}}</a>
    <a *ngIf="a.liveLat!=null||a.lat!=null" target="_blank" rel="noreferrer" [href]="'https://maps.google.com/?q='+(a.liveLat??a.lat)+','+(a.liveLng??a.lng)">{{a.liveLat!=null?(fr?'Position du véhicule':'Vehicle location'):(fr?'Position du SOS':'SOS location')}}</a>
    <a href="tel:17">{{fr?'Police au Mali':'Mali police'}} · 17</a>
    <button *ngIf="!a.acknowledged" [disabled]="busy" (click)="change(a.id,'acknowledge')">{{fr?'Prendre en charge':'Acknowledge'}}</button>
    <button *ngIf="a.acknowledged&&closing!==a.id" (click)="closing=a.id">{{fr?'Clôturer':'Resolve'}}</button>
    <ng-container *ngIf="closing===a.id">{{fr?'Incident résolu ?':'Incident resolved?'}}
     <button (click)="closing=0">{{fr?'Non':'No'}}</button><button [disabled]="busy" (click)="change(a.id,'resolve')">{{fr?'Oui':'Yes'}}</button>
    </ng-container>
   </div>
  </article>
 </aside>`,styles:[`
 aside{position:fixed;top:calc(76px + env(safe-area-inset-top));right:12px;z-index:1050;max-height:48dvh;overflow:auto;width:min(540px,calc(100vw - 24px));color:white;background:#911832;box-shadow:0 8px 36px #23020c47;border-radius:16px;overflow-wrap:anywhere}
 article,aside>p{padding:16px;border-top:1px solid #ffffff50}
 strong{font-size:17px}
 p{margin:6px 0;line-height:1.5;font-size:14px}
 div{display:flex;align-items:center;gap:8px;flex-wrap:wrap;margin-top:10px}
 a,button{display:inline-flex;align-items:center;border-radius:10px;border:1px solid white;color:white;padding:10px 12px;font-weight:600;min-height:42px;text-decoration:none;font-size:14px}
 button{color:#911832;background:white}
 `]})
export class IncidentAlerts{
 private api=inject(Api);
 private i18n=inject(I18n);
 get fr(){return this.i18n.language()==='fr'}
 alerts=signal<Incident[]>([]);
 busy=false;error='';closing=0;
 private revision=0;
 key(_:number,item:Incident){return item.id}
 private sync=effect(cleanup=>{
  this.api.safetyUpdate();
  void this.load();
  const poll=setInterval(()=>{if(!document.hidden&&this.alerts().length)void this.load()},10000);
  cleanup(()=>clearInterval(poll));
 });
 async load(){
  const revision=++this.revision;
  try{
   const result=await this.api.request<Incident[]>('/safety/incidents');
   if(revision===this.revision){this.alerts.set(result);this.error=''}
  }catch{if(revision===this.revision)this.error=this.fr?'Actualisation SOS impossible.':'Unable to refresh SOS alerts.'}
 }
 async change(id:number,action:string){
  this.busy=true;
  try{await this.api.request('/safety/incidents/'+id+'/'+action,'PUT');this.closing=0;await this.load()}
  catch(e){this.error=(e as Error).message}finally{this.busy=false}
 }
}
