import { Component, inject, OnInit } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { IonIcon } from '@ionic/angular/standalone';
import { Api, Trip, User } from './api';
import { I18n, TranslatePipe } from './i18n';

@Component({selector:'dispatcher-shared-rides',standalone:true,imports:[CommonModule,FormsModule,IonIcon,TranslatePipe],template:`
 <div class="page-heading"><div><div class="eyebrow">{{'operations'|tr}}</div><h1>{{'sharedRides'|tr}}</h1><p>{{'sharedRidesHint'|tr}}</p></div><button class="icon-button" type="button" (click)="refresh()" [attr.aria-label]="'refresh'|tr" [title]="'refresh'|tr"><ion-icon name="refresh-outline" /></button></div>
 <section class="earnings-table"><h2>{{'unassignedRides'|tr}}</h2><div class="shared-ride-list"><label class="shared-ride-item" *ngFor="let trip of candidates"><input type="checkbox" [checked]="selected.has(trip.id)" (change)="toggle(trip.id,$any($event.target).checked)"><span><strong>AS-{{trip.id}} · {{trip.passengerName}}</strong><small>{{trip.pickup.name}} → {{trip.destination.name}}</small><small>{{trip.pickupAt|date:'MMM d, y · h:mm a'}} · {{trip.passengers}} {{'passengers'|tr}} · {{trip.bags}} {{'luggage'|tr}}</small></span></label><p class="empty compact" *ngIf="!candidates.length">{{'noUnassignedRides'|tr}}</p></div><div class="earnings-pagination" *ngIf="candidatePage"><label>{{'rowsPerPage'|tr}}<select [ngModel]="candidateSize" (ngModelChange)="changeCandidateSize($event)" [ngModelOptions]="{standalone:true}"><option [ngValue]="5">5</option><option [ngValue]="10">10</option><option [ngValue]="20">20</option></select></label><span>{{candidatePage.page+1}} / {{candidatePage.totalPages||1}} · {{candidatePage.totalElements}}</span><div><button type="button" class="secondary-action" (click)="setCandidatePage(candidatePage.page-1)" [disabled]="candidatePage.page<=0">{{'previous'|tr}}</button><button type="button" class="secondary-action" (click)="setCandidatePage(candidatePage.page+1)" [disabled]="candidatePage.page+1>=candidatePage.totalPages">{{'nextPage'|tr}}</button></div></div>
 <form class="payout-entry" (ngSubmit)="submit()"><label>{{'driver'|tr}}<select name="driver" [(ngModel)]="driverId" (ngModelChange)="invalidate()" required><option [ngValue]="null">{{'selectDriver'|tr}}</option><option *ngFor="let driver of availableDrivers" [ngValue]="driver.id">{{driver.name}} · {{driver.vehicleLabel||driver.vehicle||('noVehicle'|tr)}}</option></select></label><label>{{fr?'Détour maximal par passager (min)':'Maximum extra minutes per rider'}}<input required type="number" name="limit" min="0" max="120" step="1" [(ngModel)]="limit" (ngModelChange)="invalidate()"></label>
 <button class="primary-action" [disabled]="loading || api.busy() || selected.size<2 || !driverId || limit==null || (preview && !preview.allowed)">{{preview?('createSharedGroup'|tr):(fr?'Comparer les durées':'Preview travel times')}}</button></form><section class="detour-preview" *ngIf="preview as p">
 <table><caption>{{fr?'Durées estimées à bord (min)':'Estimated minutes on board'}}</caption><thead><tr><th>{{'passenger'|tr}}</th><th>Direct</th><th>{{fr?'Partagé':'Shared'}}</th><th>{{fr?'Détour':'Extra'}}</th></tr></thead><tbody><tr *ngFor="let r of p.riders"><td>{{r.passengerName}} · AS-{{r.tripId}}</td><td>{{r.directMinutes}}</td><td>{{r.sharedMinutes}}</td><td><strong>+{{r.extraMinutes}}</strong></td></tr></tbody></table>
 <p>{{fr?'Estimation à 30 km/h, avec une marge de distance de 25 % et 2 min par arrêt.':'Estimated at 30 km/h with a 25% road-distance allowance and 2 minutes per stop.'}}</p>
 <p role="status" *ngIf="!p.allowed">{{fr?'Détour trop long. Modifiez le groupe ou la limite.':'Detour limit exceeded. Change the group or the limit.'}}</p></section></section>
 <p class="shared-ride-note">{{'sharedRideRules'|tr}}</p><section class="earnings-table" *ngIf="itinerary.length"><h2>{{'sharedItinerary'|tr}}</h2><ol class="shared-stop-list"><li *ngFor="let stop of itinerary"><strong>{{stop.sequence}}. {{stop.type==='PICKUP'?('pickupStop'|tr):stop.type==='VIA'?('extraStop'|tr):('dropoffStop'|tr)}} — {{stop.locationName}}</strong><small>{{stop.passengerName}} · AS-{{stop.tripId}}</small></li></ol></section>`})
export class DispatcherSharedRides implements OnInit {
 get availableDrivers(){return this.api.drivers().filter(d=>d.onDuty&&d.vehicleId)}

 api=inject(Api);i18n=inject(I18n);candidates:Trip[]=[];candidatePage:any={page:0,size:5,totalElements:0,totalPages:0};candidateSize=5;selected=new Set<number>();driverId:number|null=null;itinerary:any[]=[];
 limit:number|null=15; loading=false; private revision=0;
 preview:{previewKey:string;allowed:boolean;riders:{tripId:number;passengerName:string;directMinutes:number;sharedMinutes:number;extraMinutes:number}[]}|null=null;
 get fr(){return this.i18n.language()==='fr'}
 invalidate(){this.preview=null;this.revision++}
 async submit(){
   if(this.preview){if(this.preview.allowed)await this.create();return}
   const revision=this.revision;this.loading=true;
   try{const result=await this.api.request<NonNullable<typeof this.preview>>('/shared-rides/preview','POST',{driverId:this.driverId,tripIds:[...this.selected],maxDetourMinutes:this.limit});
     if(revision===this.revision)this.preview=result;
   }catch(e){this.api.error.set(String(e))}finally{this.loading=false}
 }
 ngOnInit(){void this.refresh()}
 async refresh(){try{await this.api.refresh();await this.loadCandidates(this.candidatePage.page)}catch(e){this.api.error.set(e instanceof Error?e.message:this.i18n.text('couldNotLoad'))}}
 async loadCandidates(page:number){const result=await this.api.request<any>(`/shared-rides/candidates?page=${page}&size=${this.candidateSize}`);this.candidatePage=result;this.candidates=result.content||[]}
 setCandidatePage(page:number){if(page<0||page>=this.candidatePage.totalPages)return;void this.loadCandidates(page)}
 changeCandidateSize(size:number){this.candidateSize=Number(size);void this.loadCandidates(0)}
 toggle(id:number,checked:boolean){this.invalidate();if(checked)this.selected.add(id);else this.selected.delete(id)}
 async create(){if(!this.driverId||this.selected.size<2)return;const result:{itinerary?:any[]}={};const ok=await this.api.act(async()=>{Object.assign(result,await this.api.request<any>('/shared-rides','POST',{tripIds:[...this.selected],driverId:this.driverId,maxDetourMinutes:this.limit,previewKey:this.preview?.previewKey}))},this.i18n.text('sharedGroupCreated'));if(!ok)this.invalidate();if(ok){this.itinerary=result.itinerary||[];this.selected.clear();this.invalidate();await this.refresh()}}
}
