import { Component, inject, OnInit } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { Api, Trip, User } from './api';
import { I18n, TranslatePipe } from './i18n';

@Component({selector:'dispatcher-shared-rides',standalone:true,imports:[CommonModule,FormsModule,TranslatePipe],template:`
 <div class="page-heading"><div><div class="eyebrow">{{'operations'|tr}}</div><h1>{{'sharedRides'|tr}}</h1><p>{{'sharedRidesHint'|tr}}</p></div><button class="secondary-action" (click)="refresh()">{{'refresh'|tr}}</button></div>
 <section class="earnings-table"><h2>{{'unassignedRides'|tr}}</h2><div class="shared-ride-list"><label class="shared-ride-item" *ngFor="let trip of candidates"><input type="checkbox" [checked]="selected.has(trip.id)" (change)="toggle(trip.id,$any($event.target).checked)"><span><strong>AS-{{trip.id}} · {{trip.passengerName}}</strong><small>{{trip.pickup.name}} → {{trip.destination.name}}</small><small>{{trip.pickupAt|date:'MMM d, y · h:mm a'}} · {{trip.passengers}} {{'passengers'|tr}} · {{trip.bags}} {{'luggage'|tr}}</small></span></label><p class="empty compact" *ngIf="!candidates.length">{{'noUnassignedRides'|tr}}</p></div>
 <form class="payout-entry" (ngSubmit)="create()"><label>{{'driver'|tr}}<select name="driver" [(ngModel)]="driverId" required><option [ngValue]="null">{{'selectDriver'|tr}}</option><option *ngFor="let driver of api.drivers()" [ngValue]="driver.id">{{driver.name}} · {{driver.vehicleLabel||driver.vehicle||('noVehicle'|tr)}}</option></select></label><button class="primary-action" [disabled]="api.busy() || selected.size<2 || !driverId">{{'createSharedGroup'|tr}} ({{selected.size}})</button></form></section>
 <p class="shared-ride-note">{{'sharedRideRules'|tr}}</p><section class="earnings-table" *ngIf="itinerary.length"><h2>{{'sharedItinerary'|tr}}</h2><ol class="shared-stop-list"><li *ngFor="let stop of itinerary"><strong>{{stop.sequence}}. {{stop.type==='PICKUP'?('pickupStop'|tr):('dropoffStop'|tr)}} — {{stop.locationName}}</strong><small>{{stop.passengerName}} · AS-{{stop.tripId}}</small></li></ol></section>`})
export class DispatcherSharedRides implements OnInit {
 api=inject(Api);i18n=inject(I18n);candidates:Trip[]=[];selected=new Set<number>();driverId:number|null=null;itinerary:any[]=[];
 ngOnInit(){void this.refresh()}
 async refresh(){try{await this.api.refresh();this.candidates=this.api.trips().filter(t=>t.status==='REQUESTED'&&!t.driverId)}catch(e){this.api.error.set(e instanceof Error?e.message:this.i18n.text('couldNotLoad'))}}
 toggle(id:number,checked:boolean){if(checked)this.selected.add(id);else this.selected.delete(id)}
 async create(){if(!this.driverId||this.selected.size<2)return;const result:{itinerary?:any[]}={};const ok=await this.api.act(async()=>{Object.assign(result,await this.api.request<any>('/shared-rides','POST',{tripIds:[...this.selected],driverId:this.driverId}))},this.i18n.text('sharedGroupCreated'));if(ok){this.itinerary=result.itinerary||[];this.selected.clear();await this.refresh()}}
}
