import { SafetyActions } from './safety';
import { Component, inject, computed, signal, untracked, effect } from '@angular/core';
import { LocationSharing } from './location-sharing';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { IonButton, IonIcon } from '@ionic/angular/standalone';
import { Api,Trip,isActive,statusLabel } from './api';
import { I18n, TranslatePipe, StatusPipe } from './i18n';
import { TripMap } from './map';
import { TripDetail } from './trip-detail';
@Component({selector:'driver-view',styleUrls:['./cash.css'],standalone:true,imports:[SafetyActions,CommonModule,FormsModule,IonButton,IonIcon,TripMap,TripDetail,TranslatePipe,StatusPipe],styles:[`.call-link{display:inline-flex;align-items:center;gap:8px;width:max-content;margin-top:10px;padding:9px 13px;border-radius:9px;background:var(--accent,#087c66);color:#fff;text-decoration:none;font-weight:700}.accepted-ride-actions{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:12px;width:100%;margin:14px 0}.accepted-ride-actions ion-button{width:100%;min-width:0;height:48px;min-height:48px;margin:0;--border-radius:5px;--padding-start:8px;--padding-end:8px}.accepted-ride-actions ion-button::part(native){height:48px;white-space:normal;line-height:1.2}.shared-next-stop{display:flex;align-items:center;justify-content:space-between;gap:14px;margin:14px 0;padding:14px 16px;border:1px solid var(--line);border-left:4px solid var(--accent,#087c66);border-radius:8px;background:var(--panel,#fff)}.shared-next-stop strong,.shared-next-stop span{display:block}.shared-next-stop span{margin-top:4px;color:var(--muted);font-size:14px}.shared-next-actions{display:flex;align-items:center;gap:10px;flex-shrink:0}.shared-next-actions a{display:inline-flex;align-items:center;gap:6px;font-weight:600;color:var(--accent,#087c66)}.shared-itinerary ol{padding-left:24px}.shared-itinerary li{padding:10px;border-radius:6px}.shared-itinerary li.next-stop{background:color-mix(in srgb,var(--accent,#087c66) 12%,transparent);outline:1px solid var(--accent,#087c66)}.shared-itinerary li.stop-done{opacity:.58}.shared-itinerary li strong,.shared-itinerary li small{display:block}.shared-itinerary li small{margin-top:4px;color:var(--muted)}@media(max-width:600px){.shared-next-stop{align-items:stretch;flex-direction:column}.shared-next-actions{justify-content:space-between}}`,`.shared-next-stop{display:grid;grid-template-columns:minmax(0,1fr) auto;align-items:center;gap:16px;padding:16px 18px;background:var(--panel,#fff);box-shadow:0 2px 8px rgba(18,45,39,.07)}.shared-next-stop>div:first-child strong{font-size:15px;color:var(--ink)}.shared-next-stop>div:first-child span{line-height:1.45}.shared-next-actions a,.shared-next-actions button{display:inline-flex;justify-content:center;align-items:center;gap:8px;min-width:112px;min-height:42px;margin:0;padding:9px 14px;border:1px solid var(--accent,#087c66);border-radius:8px;font:inherit;font-size:14px;font-weight:700;line-height:1.2;text-decoration:none;white-space:nowrap}.shared-next-actions a{background:var(--accent,#087c66);color:#fff}.shared-next-actions a:hover{filter:brightness(.94)}.shared-next-actions button{background:transparent;color:var(--accent,#087c66)}.shared-next-actions button:hover{background:color-mix(in srgb,var(--accent,#087c66) 8%,transparent)}.shared-group-rides{margin:18px 0;padding:16px;border:1px solid var(--line);border-radius:9px;background:var(--panel,#fff)}.shared-group-rides h4{margin:0 0 12px;font-size:15px;color:var(--ink)}.shared-group-ride{display:flex;justify-content:space-between;align-items:center;gap:14px;padding:12px 0;border-top:1px solid var(--line)}.shared-group-ride-main{min-width:0}.shared-group-ride-main strong,.shared-group-ride-main small{display:block}.shared-group-ride-main small{margin-top:4px;color:var(--muted);line-height:1.4}.shared-group-ride .accept-shared-button{flex:0 0 auto;min-height:40px;padding:8px 14px;border:0;border-radius:7px;background:var(--accent,#087c66);color:#fff;font:inherit;font-weight:700}.shared-group-ride .accept-shared-button:hover{filter:brightness(.94)}.shared-accept-prompt{margin:12px 0;padding:11px 13px;border-radius:7px;background:color-mix(in srgb,#d88a20 12%,transparent);color:var(--ink);font-size:14px;line-height:1.45}@media(max-width:650px){.shared-next-stop{grid-template-columns:1fr}.shared-next-actions{display:grid;grid-template-columns:1fr 1fr}.shared-next-actions a,.shared-next-actions button{min-width:0;width:100%;white-space:normal;text-align:center}.shared-group-ride{align-items:stretch;flex-direction:column}.shared-group-ride .accept-shared-button{width:100%}}`,` :host-context(.dark-mode) .shared-next-stop,:host-context(.dark-mode) .shared-group-rides{background:#223330;border-color:#536762;color:#edf4f1;box-shadow:none}:host-context(.dark-mode) .shared-next-stop{border-left-color:#48b59a}:host-context(.dark-mode) .shared-group-ride{border-top-color:#536762}:host-context(.dark-mode) .shared-next-actions button{color:#a9e8d0;border-color:#5fae96}:host-context(.dark-mode) .shared-next-actions button:hover{background:#29423c}:host-context(.dark-mode) .shared-accept-prompt{background:#4a3b20;color:#ffe2a6}`],template:`
 <dialog #cashDialog class="cash-confirm" aria-labelledby="cash-title" (cancel)="api.busy()&&$event.preventDefault()">
  <ng-container *ngIf="cashTarget as cash">
   <h2 id="cash-title">{{frPay?'Avez-vous reçu':'Did you receive'}} {{i18n.formatCfa(cash.amount)}}{{frPay?' en espèces ?':' in cash?'}}</h2>
   <p>AS-{{cash.id}} · {{cash.name}}</p>
   <p>{{frPay?'Confirmez uniquement après avoir reçu les espèces.':'Confirm only after you have the cash in hand.'}}</p>
   <div><button [disabled]="api.busy()" (click)="cashDialog.close()">{{frPay?'Non':'No'}}</button>
   <button class="positive" [disabled]="api.busy()" (click)="collect(cashDialog)">{{frPay?'Oui':'Yes'}}</button></div>
  </ng-container>
 </dialog>
 <div class="page-heading"><div><div class="eyebrow">{{'driver'|tr|uppercase}}</div><h1>{{'schedule'|tr}}</h1></div></div>
 <div class="driver-toolbar"><label>{{'scheduleDate'|tr}}<input type="date" [ngModel]="date()" (ngModelChange)="date.set($event)"></label><label class="checkbox-label"><input type="checkbox" [ngModel]="allDates()" (ngModelChange)="allDates.set($event)">{{'allDates'|tr}}</label><span>{{visible().length}} {{'trips'|tr}}</span></div>
 <div class="trip-workspace" *ngIf="visible().length; else noTrips"><aside class="trip-list"><button class="trip-row" *ngFor="let t of visible()" [class.selected]="selected()?.id===t.id" (click)="selectedId.set(t.id)"><div><strong>{{t.pickupAt | date:'h:mm a'}}</strong><span class="status" [attr.data-status]="t.status">{{t.viaArrived&&!t.viaCompleted ? ('arrivedAtStop'|tr) : t.status|status}}</span></div><strong>{{t.pickup.name}}</strong><span>{{t.passengerName}} · {{t.passengers}} {{'passengers'|tr|lowercase}}</span><small>{{t.pickupAt | date:'EEE, MMM d'}} · AS-{{t.id}}</small><small class="offer-clock" *ngIf="t.offerUntil" [class.urgent]="seconds(t)<=10">{{seconds(t)?seconds(t)+' s':(frPay?'En attente':'Waiting')}}</small></button></aside>
 <section class="selected-trip" *ngIf="selected() as t"><div class="tracking-heading"><div><h2>{{t.viaArrived&&!t.viaCompleted ? ('arrivedAtStop'|tr) : t.status|status}}</h2></div><a *ngIf="active(t)" class="download-link" [href]="navigation(t)" target="_blank" rel="noopener"><ion-icon name="navigate-outline" />{{'navigate'|tr}}</a></div><ride-actions *ngIf="['ACCEPTED','EN_ROUTE','ARRIVING','BOARDING','IN_TRANSIT'].includes(t.status)" [tripId]="t.id"/><trip-map [trip]="t" /><section class="shared-itinerary" *ngIf="t.sharedGroupId"><h3>{{'sharedItinerary'|tr}}</h3><div class="shared-next-stop" *ngIf="nextSharedStop() as stop"><div><strong>{{'nextSharedStop'|tr}} · {{stop.type==='PICKUP'?('pickupStop'|tr):stop.type==='VIA'?('extraStop'|tr):('dropoffStop'|tr)}}</strong><span>{{stop.passengerName}} · {{stop.locationName}}</span></div><div class="shared-next-actions"><a [href]="navigationToStop(stop)" target="_blank" rel="noopener"><ion-icon name="navigate-outline" />{{'navigate'|tr}}</a><button type="button" class="secondary-action" (click)="openSharedStop(stop)">{{'openTrip'|tr}}</button></div></div><div class="shared-group-rides" *ngIf="otherSharedTrips(t).length"><h4>{{'sharedGroupRides'|tr}}</h4><div class="shared-group-ride" *ngFor="let ride of otherSharedTrips(t)"><div class="shared-group-ride-main"><strong>{{ride.passengerName}} · AS-{{ride.id}}</strong><small>{{ride.pickup.name}} → {{ride.destination.name}} · {{ride.status|status}}</small><small *ngIf="ride.offerUntil" class="offer-clock" [class.urgent]="seconds(ride)<=10">{{seconds(ride)?seconds(ride)+' s':(frPay?'En attente':'Waiting')}}</small></div><button *ngIf="ride.status==='ASSIGNED'" type="button" class="accept-shared-button" (click)="acceptSharedRide(ride)" [disabled]="api.busy()||gps.restricted()">{{'acceptRide'|tr}}</button></div><p class="shared-accept-prompt" *ngIf="!sharedGroupAccepted(t)">{{'acceptSharedGroupFirst'|tr}}</p></div><ol><li *ngFor="let stop of sharedItinerary" [class.next-stop]="isNextSharedStop(stop)" [class.stop-done]="isSharedStopComplete(stop)"><span class="status" [attr.data-status]="stop.type==='PICKUP'?'ASSIGNED':'COMPLETED'">{{stop.type==='PICKUP'?('pickupStop'|tr):stop.type==='VIA'?('extraStop'|tr):('dropoffStop'|tr)}}</span> <strong>{{stop.locationName}}</strong><small>{{stop.passengerName}} · AS-{{stop.tripId}} · {{isSharedStopComplete(stop)?('stopDone'|tr):isNextSharedStop(stop)?('nextStop'|tr):''}}</small></li></ol></section>
  <div *ngIf="t.offerUntil" class="offer-clock" [class.urgent]="seconds(t)<=10" role="timer">
   {{seconds(t)?(frPay?'Répondez dans les ':'Respond within ')+seconds(t)+' s':(frPay?'Délai écoulé · Vérification des disponibilités':'Time elapsed · Checking availability')}}
  </div>
  <div class="driver-actions" *ngIf="active(t)"><div *ngIf="t.status==='ASSIGNED'" class="actions"><ion-button (click)="status(t,'ACCEPTED')" [disabled]="api.busy()||gps.restricted()"><ion-icon slot="start" name="checkmark-outline" />Accept route</ion-button><ion-button fill="outline" color="danger" (click)="decline(t)" [disabled]="api.busy()">Decline</ion-button></div>
   <div class="accepted-ride-actions" *ngIf="t.status==='ACCEPTED'"><ion-button *ngIf="canAdvance(t,'EN_ROUTE') && sharedGroupAccepted(t)" (click)="status(t,'EN_ROUTE')" [disabled]="api.busy()||gps.restricted()">{{next(t)!.label}}<ion-icon slot="end" name="arrow-forward-outline" /></ion-button><ion-button fill="outline" color="danger" (click)="releaseRide(t)" [disabled]="api.busy()"><ion-icon slot="start" name="close-circle-outline" />{{'releaseRide'|tr}}</ion-button></div>
   <section class="cash-card" *ngIf="t.paymentMethod==='CASH'&&t.cashDueXof!=null">
    <strong>{{frPay?'Paiement en espèces':'Cash payment'}} · AS-{{t.id}}</strong>
    <ng-container *ngIf="t.cashDueXof>0;else collected">
     <b>{{i18n.formatCfa(t.cashDueXof)}}</b>
     <p>{{frPay?'Encaissez le montant avant de démarrer le trajet.':'Collect this amount before starting the ride.'}}</p>
     <ion-button *ngIf="t.status==='BOARDING'" expand="block" (click)="openCash(t,cashDialog)" [disabled]="api.busy()">{{frPay?'Confirmer l’encaissement':'Confirm cash received'}}</ion-button>
    </ng-container>
    <ng-template #collected><p>{{frPay?'Paiement reçu. Vous pouvez démarrer.':'Payment received. You can start the ride.'}}</p></ng-template>
   </section>
   <ion-button *ngIf="!(t.status==='BOARDING'&&(t.cashDueXof??0)>0) && next(t) && t.status!=='ASSIGNED' && t.status!=='ACCEPTED' && canAdvance(t,next(t)!.status)" expand="block" (click)="status(t,next(t)!.status)" [disabled]="api.busy()">{{next(t)!.label}}<ion-icon slot="end" name="arrow-forward-outline" /></ion-button>
   <ion-button *ngIf="t.status==='ARRIVING'" fill="outline" color="danger" expand="block" (click)="noShowTarget=t" [disabled]="api.busy() || !canReportNoShow(t)">{{'reportNoShow'|tr}}</ion-button><small *ngIf="t.status==='ARRIVING' && !canReportNoShow(t)">{{'noShowWait'|tr:{minutes:noShowGraceMinutes(t)} }}</small>
   <div class="location-controls" *ngIf="canShare(t)&&gps.fix()"><label>ETA override (minutes)<input type="number" [(ngModel)]="etaOverride" min="0" max="240" placeholder="Automatic"></label><ion-button fill="clear" (click)="resend()">Update ETA</ion-button></div>
  </div><trip-detail [trip]="t" /></section></div>
 <ng-template #noTrips><div class="empty"><ion-icon name="calendar-outline" /><h2>No routes scheduled</h2><p>{{allDates() ? 'Your assignments will appear here.' : 'No trips for this date.'}}</p><ion-button *ngIf="!allDates()" fill="outline" (click)="allDates.set(true)">View all dates</ion-button></div></ng-template><div class="confirm-backdrop" *ngIf="declineTarget" (click)="declineTarget=null"><section class="confirm-dialog" role="dialog" aria-modal="true" aria-labelledby="driver-decline-title" (click)="$event.stopPropagation()"><div class="confirm-dialog-icon"><ion-icon name="help-circle-outline" /></div><h2 id="driver-decline-title">{{'decline'|tr}}?</h2><p>{{'declineConfirm'|tr}}</p><div class="confirm-dialog-actions"><button type="button" class="text-button" (click)="declineTarget=null">{{'no'|tr}}</button><ion-button color="danger" (click)="confirmDecline()" [disabled]="api.busy()">{{'yes'|tr}}</ion-button></div></section></div><div class="confirm-backdrop" *ngIf="releaseTarget" (click)="releaseTarget=null"><section class="confirm-dialog" role="dialog" aria-modal="true" aria-labelledby="driver-release-title" (click)="$event.stopPropagation()"><div class="confirm-dialog-icon"><ion-icon name="help-circle-outline" /></div><h2 id="driver-release-title">{{'releaseRideTitle'|tr}}</h2><p>{{'releaseRideConfirm'|tr}}</p><div class="confirm-dialog-actions"><button type="button" class="text-button" (click)="releaseTarget=null">{{'no'|tr}}</button><ion-button color="danger" (click)="confirmRelease()" [disabled]="api.busy()">{{'yes'|tr}}</ion-button></div></section></div><div class="confirm-backdrop" *ngIf="noShowTarget" (click)="noShowTarget=null"><section class="confirm-dialog" role="dialog" aria-modal="true" aria-labelledby="driver-no-show-title" (click)="$event.stopPropagation()"><div class="confirm-dialog-icon"><ion-icon name="help-circle-outline" /></div><h2 id="driver-no-show-title">{{'noShowTitle'|tr}}</h2><p>{{'noShowConfirm'|tr}}</p><div class="confirm-dialog-actions"><button type="button" class="text-button" (click)="noShowTarget=null">{{'no'|tr}}</button><ion-button color="danger" (click)="confirmNoShow()" [disabled]="api.busy()">{{'yes'|tr}}</ion-button></div></section></div>`})
 export class Driver {
 get frPay(){return this.i18n.language()==='fr'}
 cashTarget?:{id:number,name:string,amount:number,version:number,requestId:string};
 openCash(t:Trip,dialog:HTMLDialogElement){
  if(!t.cashDueXof)return;
  this.cashTarget={id:t.id,name:t.passengerName,amount:t.cashDueXof,version:t.version,requestId:crypto.randomUUID()};
  dialog.showModal();
 }
 async collect(dialog:HTMLDialogElement){
  const target=this.cashTarget;
  if(!target||this.api.busy())return;
  await this.api.act(async()=>{
   const saved=await this.api.request<Trip>('/trips/'+target.id+'/cash','POST',
    {amountXof:target.amount,version:target.version,requestId:target.requestId});
   this.api.trips.update(rows=>rows.map(t=>t.id===saved.id&&t.version<=saved.version?saved:t));
  },this.frPay?'Paiement enregistré.':'Cash payment recorded.');
  dialog.close();
  this.cashTarget=undefined;
 }
 declineTarget:Trip|null=null;releaseTarget:Trip|null=null;noShowTarget:Trip|null=null;
 api=inject(Api);i18n=inject(I18n);label=statusLabel;active=isActive;date=signal(new Date().toLocaleDateString('en-CA'));allDates=signal(false);selectedId=signal<number|null>(null);gps=inject(LocationSharing);etaOverride:number|null=null;sending=false;lastEtaAt=0;lastEta:number|null=null;sharedItinerary:any[]=[];private itineraryKey='';
 visible=computed(()=>this.api.trips().filter(t=>t.status==='ASSIGNED'||this.allDates()||new Date(t.pickupAt).toLocaleDateString('en-CA')===this.date()||this.needsCompletion(t)||t.id===this.selectedId()));selected=computed(()=>this.visible().find(t=>t.id===this.selectedId())||this.visible().find(t=>this.needsCompletion(t))||this.visible().find(isActive)||this.visible()[0]||null);completed=computed(()=>this.visible().filter(t=>t.status==='COMPLETED').length);
 private now=signal(Date.now());
 private clock=effect(cleanup=>{
   if(!this.api.trips().some(t=>t.status==='ASSIGNED'&&t.offerUntil))return;
   this.now.set(Date.now());
   const timer=setInterval(()=>this.now.set(Date.now()),1000);
   cleanup(()=>clearInterval(timer));
 });
 seconds(t:Trip){return Math.min(60,Math.max(0,Math.ceil((Date.parse(t.offerUntil||'')-this.now())/1000)))}
 constructor(){
  let previous='';
  effect(()=>{
   const fix=this.gps.fix();
   const t=this.selected();
   const key=t?.id+':'+t?.status+':'+t?.version;
   if(previous!==key){this.etaOverride=null;this.etaKey='';this.lastEtaAt=0;previous=key}
   if(fix&&t&&this.canShare(t)&&Date.now()-this.lastEtaAt>=60000)untracked(()=>void this.send(fix));
  });
  effect(()=>{const trip=this.selected();const key=trip?.sharedGroupId?trip.id+':'+this.api.trips().filter(t=>t.sharedGroupId===trip.sharedGroupId).map(t=>t.id+'-'+t.version).join(','):'';
 if(key===this.itineraryKey)return;this.itineraryKey=key;this.sharedItinerary=[];if(key&&trip)void this.loadSharedItinerary(trip.id,key)})}
 async loadSharedItinerary(tripId:number,key:string){try{const stops=await this.api.request<any[]>(`/trips/${tripId}/shared-itinerary`);if(key===this.itineraryKey)this.sharedItinerary=stops}catch(e){if(key!==this.itineraryKey)return;this.itineraryKey='';this.api.error.set(e instanceof Error?e.message:this.i18n.text('couldNotLoad'))}}
 isSharedStopComplete(stop:any){const trip=this.api.trips().find(item=>item.id===stop.tripId);if(!trip)return true;if(stop.type==='VIA')return trip.viaCompleted||!isActive(trip);return stop.type==='PICKUP'?['IN_TRANSIT','COMPLETED','CANCELLED'].includes(trip.status):['COMPLETED','CANCELLED'].includes(trip.status)}
 nextSharedStop(){return this.sharedItinerary.find(stop=>!this.isSharedStopComplete(stop))||null}
 isNextSharedStop(stop:any){const next=this.nextSharedStop();return !!next&&next.sequence===stop.sequence}
 otherSharedTrips(trip:Trip){return trip.sharedGroupId?this.api.trips().filter(item=>item.sharedGroupId===trip.sharedGroupId&&item.id!==trip.id&&isActive(item)).sort((a,b)=>a.pickupAt.localeCompare(b.pickupAt)):[]}
 sharedGroupAccepted(trip:Trip){if(!trip.sharedGroupId)return true;const group=this.api.trips().filter(item=>item.sharedGroupId===trip.sharedGroupId&&isActive(item));return group.length>0&&group.every(item=>!['ASSIGNED','REQUESTED'].includes(item.status))}
 canAdvance(trip:Trip,nextStatus:string){if(!trip.sharedGroupId)return true;const stop=this.nextSharedStop();if(nextStatus==='EN_ROUTE')return this.sharedGroupAccepted(trip)&&!!stop&&stop.type==='PICKUP'&&stop.tripId===trip.id;if(nextStatus==='ARRIVED_AT_STOP'||nextStatus==='CONFIRM_STOP')return stop?.type==='VIA'&&stop.tripId===trip.id;if(nextStatus==='COMPLETED')return !!stop&&(stop.type==='DROPOFF'&&stop.tripId===trip.id);return true}
 private stopLocation(stop:any){
  const trip=this.api.trips().find(item=>item.id===stop.tripId);
  if(!trip)return null;
  return stop.type==='PICKUP'?trip.pickup:(stop.type==='VIA'?trip.via:trip.destination);
 }
 navigationToStop(stop:any){
  const location=this.stopLocation(stop);
  return location?`https://www.google.com/maps/dir/?api=1&destination=${location.lat},${location.lng}&travelmode=driving`:'#';
 }
 private etaKey='';
 private etaStops(t:Trip):number[][]{
  if(!t.sharedGroupId){
   const dest=t.status!=='IN_TRANSIT'?t.pickup:(t.via&&!t.viaCompleted?t.via:t.destination);
   return [[dest.lng,dest.lat]];
  }
  // Include prior shared stops so this rider never gets another rider's arrival time.
  const stops:number[][]=[];
  for(const stop of this.sharedItinerary){
   if(this.isSharedStopComplete(stop))continue;
   const trip=this.api.trips().find(item=>item.id===stop.tripId);
   const place=this.stopLocation(stop);
   if(!place||trip?.sharedGroupId!==t.sharedGroupId)return [];
   stops.push([place.lng,place.lat]);
   if(stop.tripId===t.id)return stops;
  }
  return [];
 }
 openSharedStop(stop:any){const trip=this.api.trips().find(item=>item.id===stop.tripId);if(trip)this.selectedId.set(trip.id)}
 acceptSharedRide(trip:Trip){this.status(trip,'ACCEPTED')}
 needsCompletion(t:Trip){return ['EN_ROUTE','ARRIVING','BOARDING','IN_TRANSIT'].includes(t.status)}
 next(t:Trip){if(t.status==='IN_TRANSIT'&&t.via&&!t.viaCompleted)return t.viaArrived?{status:'CONFIRM_STOP',label:this.i18n.text('confirmStopContinue')}:{status:'ARRIVED_AT_STOP',label:this.i18n.text('arriveAtStop')};const n=({ASSIGNED:{status:'ACCEPTED',key:'acceptRoute'},ACCEPTED:{status:'EN_ROUTE',key:'startDriving'},EN_ROUTE:{status:'ARRIVING',key:'markArriving'},ARRIVING:{status:'BOARDING',key:'startBoarding'},BOARDING:{status:'IN_TRANSIT',key:'startJourney'},IN_TRANSIT:{status:'COMPLETED',key:'completeTrip'}} as Record<string,{status:string;key:string}>)[t.status];return n&&{status:n.status,label:this.i18n.text(n.key)}}
 async status(t:Trip,status:string){const ok=await this.api.act(()=>this.api.request('/trips/'+t.id+'/status','PUT',{status,version:t.version}),'Trip updated.');if(!ok&&status==='ACCEPTED')await this.api.refresh();if(ok&&status==='IN_TRANSIT'&&t.sharedGroupId){const next=this.nextSharedStop();if(next&&next.tripId!==t.id)this.openSharedStop(next)}}
 decline(t:Trip){this.declineTarget=t}
 confirmDecline(){const t=this.declineTarget;if(!t)return;this.declineTarget=null;this.status(t,'REQUESTED')}
 canReportNoShow(t:Trip){return !!t.noShowAvailableAt&&Date.now()>=Date.parse(t.noShowAvailableAt)}
 noShowGraceMinutes(t:Trip){return t.arrivedAt&&t.noShowAvailableAt?Math.max(1,Math.round((Date.parse(t.noShowAvailableAt)-Date.parse(t.arrivedAt))/60000)):10}
 async confirmNoShow(){const t=this.noShowTarget;if(!t)return;const ok=await this.api.act(()=>this.api.request('/trips/'+t.id+'/no-show','PUT',{version:t.version}),this.i18n.text('noShowReported'));if(ok)this.noShowTarget=null}
 releaseRide(t:Trip){this.releaseTarget=t}
 async confirmRelease(){const t=this.releaseTarget;if(!t)return;const ok=await this.api.act(()=>this.api.request('/trips/'+t.id+'/status','PUT',{status:'REQUESTED',version:t.version}),this.i18n.text('rideReleasedToDispatch'));if(ok)this.releaseTarget=null}
 navigation(t:Trip){const stop=t.sharedGroupId?this.nextSharedStop():null;if(stop)return this.navigationToStop(stop);const destination=t.status!=='IN_TRANSIT'?t.pickup:(t.via&&!t.viaCompleted?t.via:t.destination);return `https://www.google.com/maps/dir/?api=1&destination=${destination.lat},${destination.lng}&travelmode=driving`}
 canShare(t:Trip){return ['EN_ROUTE','ARRIVING','BOARDING','IN_TRANSIT'].includes(t.status)}
 async send(p:GeolocationPosition){
  const t=this.selected();
  if(!t||!this.canShare(t)||this.sending)return;
  this.sending=true;
  try{
  let eta=this.etaOverride;
  if(eta!==null&&(!Number.isInteger(eta)||eta<0||eta>240))throw new Error('ETA must be a whole number between 0 and 240.');
  const stops=this.etaStops(t);
  const key=JSON.stringify([t.id,stops]);
  if(key!==this.etaKey){this.etaKey=key;this.lastEta=null;this.lastEtaAt=0}
  if(eta===null&&stops.length){
   if(Date.now()-this.lastEtaAt>=60000){
    try{
     const route=await this.api.request<{durationSeconds:number}>('/route','POST',
       {coordinates:[[p.coords.longitude,p.coords.latitude],...stops]});
     this.lastEta=Math.min(240,Math.ceil(route.durationSeconds/60));
    }catch{this.lastEta=null}
    this.lastEtaAt=Date.now();
   }
   eta=this.lastEta;
  }
  const current=this.selected();
  if(this.gps.fix()!==p||current?.id!==t.id||key!==JSON.stringify([current.id,this.etaStops(current)])){this.lastEtaAt=0;return}
  const update=await this.api.request<Trip>('/trips/'+t.id+'/location','PUT',{lat:p.coords.latitude,lng:p.coords.longitude,etaMinutes:eta,etaOnly:true});if(this.selected()?.id!==t.id)return;
  this.api.trips.update(rows=>rows.map(row=>row.id===update.id&&row.version===update.version?update:row));
  this.lastEtaAt=Date.now();
 }catch(e){this.api.error.set(e instanceof Error?e.message:'Location update failed.')}finally{this.sending=false}}
 resend(){const fix=this.gps.fix();if(fix)void this.send(fix)}
}
