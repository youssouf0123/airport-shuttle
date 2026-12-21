import {RouterLink} from '@angular/router';
import { TripPayments } from './trip-payments';
import { Component, inject, computed, signal, effect } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { IonButton, IonIcon } from '@ionic/angular/standalone';
import { ActivatedRoute } from '@angular/router';
import { Api,Trip,User,Vehicle,AssignmentOption,isActive,statusLabel } from './api';
import { I18n, TranslatePipe, StatusPipe } from './i18n';
import { TripMap } from './map';
import { TripDetail } from './trip-detail';
@Component({selector:'dispatcher-view',standalone:true,imports:[RouterLink,TripPayments,CommonModule,FormsModule,IonButton,IonIcon,TripMap,TripDetail,TranslatePipe,StatusPipe],styles:[`
 .expiry-alert{display:grid;gap:6px;padding:15px 18px;background:#fff6df;color:#724509;border:1px solid #e3bf76;border-radius:14px;margin:0 0 16px;font-size:14px;line-height:1.5;overflow-wrap:anywhere}
 .expiry-alert a{color:inherit;font-weight:bold}
 :host-context(.dark-mode) .expiry-alert{color:#ffe0a8;background:#372d1c;border-color:#916e33}

 .offer-clock{display:inline-flex;align-items:center;gap:6px;border-radius:10px;background:#dcf6ed;color:#075d4e;padding:6px 10px;margin:5px 0;font-size:13px;font-weight:650;line-height:1.4;font-variant-numeric:tabular-nums;white-space:normal;overflow-wrap:anywhere}
 .offer-clock.urgent,.auto-notice.urgent{background:#ffedcf;color:#873d08;border-color:#e6b671}
 :host-context(.dark-mode) .offer-clock{background:#163d37;color:#99ebd9}
 :host-context(.dark-mode) .offer-clock.urgent,:host-context(.dark-mode) .auto-notice.urgent{background:#442c18;color:#ffda99;border-color:#876031}
 .dispatch-mode,.auto-notice{display:flex;align-items:center;justify-content:space-between;gap:16px;padding:14px 18px;border-radius:14px;margin-bottom:16px;border:1px solid #cadbd8;background:#f5faf9;color:#183a35;font-size:14px;line-height:1.45}
 .dispatch-mode{cursor:pointer}
 .dispatch-mode strong{display:block;font-size:16px}
 .dispatch-mode small{display:block;font-size:13px;color:#48625e}
 .dispatch-mode input{appearance:none;flex:0 0 48px;width:48px;height:28px;padding:3px;margin:0;border:none;border-radius:20px;background:#667781;cursor:pointer}
 .dispatch-mode input:before{content:'';display:block;width:22px;height:22px;border-radius:50%;background:white;transition:transform .15s}
 .dispatch-mode input:checked{background:#087660}
 .dispatch-mode input:checked:before{transform:translateX(20px)}
 .dispatch-mode input:focus-visible{outline:3px solid #249cbd;outline-offset:3px}
 .dispatch-mode input:disabled{opacity:.6}
 .auto-notice{background:#dcf7ed;overflow-wrap:anywhere;margin-bottom:8px}
 .auto-notice button{color:inherit;background:transparent;font-size:22px;padding:6px 10px;cursor:pointer}
 :host-context(.dark-mode) .dispatch-mode,:host-context(.dark-mode) .auto-notice{background:#17302f;color:#eefbf8;border-color:#39605d}
 :host-context(.dark-mode) .dispatch-mode small{color:#bbd8d3}
 .cancel-trip{
   --text:#a51c33;--fill:#fff2f3;--edge:#efacb6;--hover:#ffe2e6;
   display:inline-flex;align-items:center;justify-content:center;gap:9px;
   min-height:46px;margin:16px 0 0;padding:11px 17px;border:1px solid var(--edge);
   border-radius:11px;background:var(--fill);color:var(--text);cursor:pointer;
   font-size:15px;font-weight:600;line-height:1.3;
   transition:background-color .15s,border-color .15s;
 }
 :host-context(.dark-mode) .cancel-trip{
   --text:#ffb4c0;--fill:#392328;--edge:#95515f;--hover:#512a33;
 }
 .cancel-trip:hover:enabled{background:var(--hover);border-color:var(--text)}
 .cancel-trip:focus-visible{outline:2px solid var(--text);outline-offset:3px}
 .cancel-trip:disabled{opacity:.55;cursor:not-allowed}
 @media(max-width:600px){.cancel-trip{width:100%}}
 `],template:`
 <div class="page-heading" *ngIf="!managementPage"><div><div class="eyebrow">{{'operations'|tr}}</div><h1>{{'tripQueue'|tr}}</h1></div><div class="date-label">{{today | date:'EEEE, MMMM d'}}<button class="icon-button" aria-label="Refresh trips" title="Refresh trips" (click)="api.refresh()"><ion-icon name="refresh-outline" /></button></div></div>
 <div class="page-heading" *ngIf="managementPage"><div><div class="eyebrow">{{'operations'|tr}}</div><h1>{{'driverVehicleManagement'|tr}}</h1></div></div>
 <ng-container *ngIf="api.care() as c"><a *ngIf="c.documents+c.service>0" class="care-alert" routerLink="/fleet-care"><strong>{{i18n.language()==='fr'?'Alertes du parc':'Fleet alerts'}}</strong><span>{{c.service}} {{i18n.language()==='fr'?'entretiens':'service reminders'}} · {{c.documents}} {{i18n.language()==='fr'?'documents':'document alerts'}} →</span></a></ng-container>
 <ng-container *ngIf="!managementPage">
  <label class="dispatch-mode" *ngIf="api.queuePage() as queue">
   <span><strong>{{french?'Attribution automatique':'Auto-assign'}}</strong>
    <small id="auto-help">{{queue.autoAssign
      ? (french?'Chaque demande est attribuée au chauffeur disponible le plus proche.':'Assign each request to the nearest available driver.')
      : (french?'Vous avez 5 minutes pour attribuer une course avant l’attribution automatique.':'Assign rides manually for 5 minutes. After that, the nearest available driver is assigned automatically.')}}</small>
   </span>
   <input type="checkbox" role="switch" [attr.aria-label]="french?'Attribution automatique':'Auto-assign'" aria-describedby="auto-help"
     [checked]="queue.autoAssign" [disabled]="api.busy()" (change)="toggleAssignment($event)">
  </label>
  <div class="expiry-alert" *ngIf="api.queuePage()?.documentAlerts?.length" role="status">
    <strong>{{french?'Documents à renouveler':'Document renewals'}}</strong>
    <div *ngFor="let doc of api.queuePage()?.documentAlerts">
      {{doc.label}} · {{doc.kind==='LICENSE'?(french?'Permis':'Driver license'):(french?'Assurance':'Vehicle insurance')}} ·
      <b>{{expired(doc.expires)?(french?'Expiré · Attribution bloquée':'Expired · Dispatch blocked'):(french?'Expire le':'Expires')}} {{doc.expires}}</b>
    </div>
    <span>{{french?'Renouvelez le document ou changez de véhicule si l’assurance a expiré.':'Renew the document or switch vehicles if insurance has expired.'}}</span>
    <a *ngIf="api.manager" routerLink="/fleet-care">{{french?'Voir le parc':'Open Fleet Care'}} →</a>
   </div>
   <div aria-live="polite">
   <div class="auto-notice" [class.urgent]="notice.escalation" *ngFor="let notice of api.queuePage()?.assignmentNotices;trackBy:noticeKey">
    <span><strong>AS-{{notice.tripId}}</strong> · {{notice.escalation?(french?'Trois offres sans succès. Vérifiez la course.':'Three unsuccessful offers. Please review this ride.'):(french?'Attribution automatique à ':'Automatically assigned to ')+notice.message}}</span>
    <button type="button" [attr.aria-label]="french?'Fermer':'Dismiss'" [disabled]="api.busy()" (click)="dismissAssignment(notice.id)">×</button>
   </div>
  </div>
 </ng-container>
 <div class="metrics" *ngIf="!managementPage"><div><span>{{'awaitingDispatchMetric'|tr}}</span><strong>{{pending()}}</strong></div><div><span>{{'activeTrips'|tr}}</span><strong>{{active()}}</strong></div><div><span>{{'drivers'|tr}}</span><strong>{{api.drivers().length}}</strong></div><div><span>{{'completedToday'|tr}}</span><strong>{{completed()}}</strong></div></div>
 <ng-container *ngIf="managementPage">
 <section class="resource-panel"><div class="section-heading"><div><h2>{{'driverVehicleManagement'|tr}}</h2><span>{{'driverVehicleHint'|tr}}</span></div><ion-button fill="outline" (click)="managementOpen=!managementOpen">{{managementOpen ? ('closeManagement'|tr) : ('manageDrivers'|tr)}}</ion-button></div><div *ngIf="managementOpen" class="resource-content"><form class="driver-form" ngNativeValidate (ngSubmit)="saveDriver()"><h3>{{editingDriverId ? ('editDriver'|tr) : ('registerDriver'|tr)}}</h3><div class="form-row"><label>{{'firstName'|tr}}<input name="driverFirstName" [(ngModel)]="driverForm.firstName" required maxlength="50"></label><label>{{'lastName'|tr}}<input name="driverLastName" [(ngModel)]="driverForm.lastName" required maxlength="50"></label><label>{{'phone'|tr}}<input name="driverPhone" type="tel" [(ngModel)]="driverForm.phone" required maxlength="30" autocomplete="tel"></label><label>{{'email'|tr}}<input name="driverEmail" type="email" [(ngModel)]="driverForm.email" required maxlength="190"></label></div><div class="form-row" *ngIf="!editingDriverId"><label>{{'temporaryPassword'|tr}}<input name="driverPassword" type="password" [(ngModel)]="driverForm.password" required minlength="10" maxlength="72"></label><label class="vehicle-label"><span class="label-line"><span>{{'vehicleName'|tr}}</span><button type="button" class="add-vehicle-button" aria-label="{{'addVehicle'|tr}}" title="{{'addVehicle'|tr}}" (click)="openVehicleDialog()">+</button></span><select name="vehicle" [(ngModel)]="driverForm.vehicle" required><option value="">{{'selectVehicle'|tr}}</option><option *ngFor="let v of api.vehicles()" [value]="formatVehicle(v)">{{formatVehicle(v)}}</option></select><div class="vehicle-summary" *ngIf="selectedVehicle() as v"><span>{{vehicleDetails(v)}}</span><button type="button" class="clear-vehicle-button" (click)="clearVehicle()" [attr.aria-label]="'clearVehicle'|tr" [title]="'clearVehicle'|tr">×</button></div></label></div><div class="form-row" *ngIf="editingDriverId"><label>{{'newDriverPassword'|tr}}<input name="driverPasswordEdit" type="password" [(ngModel)]="driverForm.password" minlength="10" maxlength="72" autocomplete="new-password"><small class="field-hint">{{'driverPasswordHint'|tr}}</small></label><label class="vehicle-label"><span class="label-line"><span>{{'vehicleName'|tr}}</span><button type="button" class="add-vehicle-button" aria-label="{{'addVehicle'|tr}}" title="{{'addVehicle'|tr}}" (click)="openVehicleDialog()">+</button></span><select name="vehicleEdit" [(ngModel)]="driverForm.vehicle" required><option value="">{{'selectVehicle'|tr}}</option><option *ngFor="let v of api.vehicles()" [value]="formatVehicle(v)">{{formatVehicle(v)}}</option></select><div class="vehicle-summary" *ngIf="selectedVehicle() as v"><span>{{vehicleDetails(v)}}</span><button type="button" class="clear-vehicle-button" (click)="clearVehicle()" [attr.aria-label]="'clearVehicle'|tr" [title]="'clearVehicle'|tr">×</button></div></label></div><div class="actions"><ion-button type="submit" [disabled]="api.busy()">{{api.busy() ? ('saving'|tr) : editingDriverId ? ('saveDriver'|tr) : ('registerDriver'|tr)}}</ion-button><button type="button" class="text-button compact-button" *ngIf="editingDriverId" (click)="newDriver()">{{'cancel'|tr}}</button></div></form><div class="driver-directory"><h3>{{'registeredDrivers'|tr}}</h3><div class="driver-record" *ngFor="let d of api.drivers()"><span class="driver-record-avatar">{{initials(d.name)}}</span><span><strong>{{d.name}}</strong><small>{{d.email}} · {{d.vehicle}}</small></span><button type="button" class="icon-button" [attr.aria-label]="'editDriver'|tr" (click)="editDriver(d)"><ion-icon name="create-outline" /></button></div></div></div><div class="vehicle-modal-backdrop" *ngIf="vehicleDialogOpen" (click)="closeVehicleDialog()"><section class="vehicle-modal" role="dialog" aria-modal="true" aria-labelledby="vehicle-dialog-title" (click)="$event.stopPropagation()"><div class="vehicle-modal-heading"><h2 id="vehicle-dialog-title">{{'addVehicle'|tr}}</h2><button type="button" class="icon-button" [attr.aria-label]="'closeManagement'|tr" (click)="closeVehicleDialog()"><ion-icon name="close-outline" /></button></div><form ngNativeValidate (ngSubmit)="saveVehicle()"><label>{{'vehicleYear'|tr}}<select name="vehicleYear" [(ngModel)]="vehicleForm.year" required><option *ngFor="let year of vehicleYears" [ngValue]="year">{{year}}</option></select></label><label>{{'vehicleMake'|tr}}<select name="vehicleMake" [(ngModel)]="vehicleForm.make" required><option value="">{{'chooseMake'|tr}}</option><option *ngFor="let make of vehicleMakes" [value]="make">{{make}}</option></select></label><label>{{'vehicleModel'|tr}}<select name="vehicleModel" [(ngModel)]="vehicleForm.model" required><option value="">{{'chooseModel'|tr}}</option><option *ngFor="let model of vehicleModels" [value]="model">{{model}}</option></select></label><label>{{'vehicleColor'|tr}}<select name="vehicleColor" [(ngModel)]="vehicleForm.color" required><option *ngFor="let color of vehicleColors" [value]="color">{{color}}</option></select></label><label>{{'vehicleDoors'|tr}}<select name="vehicleDoors" [(ngModel)]="vehicleForm.doors" required><option *ngFor="let doors of vehicleDoors" [value]="doors">{{doors}}</option></select></label><label>{{'vehicleSeatbelts'|tr}}<select name="vehicleSeatbelts" [(ngModel)]="vehicleForm.seatbelts" required><option *ngFor="let belts of vehicleSeatbeltOptions" [ngValue]="belts">{{belts}} {{'seatbelts'|tr}}</option></select></label><label class="checkbox-label"><input type="checkbox" name="wheelchairRamp" [(ngModel)]="vehicleForm.wheelchairRamp">{{'wheelchairRamp'|tr}}</label><ion-button type="submit" expand="block" [disabled]="api.busy()">{{'continue'|tr}}</ion-button></form></section></div></section>
 </ng-container><div class="dispatch-layout" *ngIf="!managementPage"><section class="dispatch-map"><trip-map [trip]="selected()" /><div class="map-foot" *ngIf="selected() as t"><span>AS-{{t.id}} · {{t.driverName || ('unassigned'|tr)}}</span><span>{{t.locationAt ? ('gpsUpdated'|tr)+' '+(t.locationAt | date:'h:mm:ss a') : ('waitingGps'|tr)}}</span></div></section>
 <section class="dispatch-controls"><div class="section-heading"><h2>{{'tripQueue'|tr}}</h2><span>{{api.queuePage()?.totalElements||0}} {{'trips'|tr}}</span></div><div class="queue-filters"><label class="search-label">{{'search'|tr}}<input type="search" placeholder="{{'searchPlaceholder'|tr}}" [ngModel]="query()" (ngModelChange)="query.set($event)"></label><label>{{'status'|tr}}<select [ngModel]="filter()" (ngModelChange)="filter.set($event);applyQueueFilters()"><option value="attention">{{i18n.language()==='fr'?'À vérifier':'Needs attention'}}</option><option value="active">{{'activeTrips'|tr}}</option><option value="REQUESTED">{{'awaitingDispatch'|tr}}</option><option value="COMPLETED">{{'completedStatus'|tr}}</option><option value="all">{{'allTrips'|tr}}</option></select></label><button type="button" class="primary-action" (click)="applyQueueFilters()">{{'search'|tr}}</button></div>
 <div class="queue"><button *ngFor="let t of filtered()" class="queue-row" [class.selected]="selected()?.id===t.id" (click)="select(t)"><span class="queue-time">{{t.pickupAt | date:'h:mm a'}}<small>{{t.pickupAt | date:'MMM d'}}</small></span><span><strong>{{t.passengerName}}</strong><small>{{t.pickup.name}} → {{t.destination.name}}</small><small class="offer-clock" *ngIf="t.offerUntil" [class.urgent]="seconds(t)<=10">{{seconds(t)?seconds(t)+' s':(french?'En attente':'Waiting')}}</small><small *ngIf="attentionReason(t) as reason">{{reason}}</small></span><span class="status" [attr.data-status]="t.status">{{t.status|status}}</span></button><div class="empty compact" *ngIf="!filtered().length">{{'noMatch'|tr}}</div></div><div class="earnings-pagination" *ngIf="api.queuePage() as qp"><label>{{'rowsPerPage'|tr}}<select [ngModel]="qp.size" (ngModelChange)="changeQueueSize($event)"><option [ngValue]="5">5</option><option [ngValue]="10">10</option><option [ngValue]="20">20</option></select></label><span>{{qp.page+1}} / {{qp.totalPages||1}} · {{qp.totalElements}}</span><div><button type="button" class="secondary-action" (click)="setQueuePage(qp.page-1)" [disabled]="qp.page<=0">{{'previous'|tr}}</button><button type="button" class="secondary-action" (click)="setQueuePage(qp.page+1)" [disabled]="qp.page+1>=qp.totalPages">{{'nextPage'|tr}}</button></div></div>
 <ng-container *ngIf="selected() as t"><div class="override-heading"><h2>Trip AS-{{t.id}}</h2><span>{{t.passengers}} {{'passengers'|tr|lowercase}} · {{t.bags}} {{'luggage'|tr|lowercase}}</span></div>
  <div *ngIf="t.offerUntil" class="offer-clock" [class.urgent]="seconds(t)<=10" role="timer">
   {{seconds(t)?(french?'Réponse dans les ':'Driver response due in ')+seconds(t)+' s':(french?'En attente d’un autre chauffeur':'Waiting for another available driver')}}
  </div>
  <div *ngIf="t.offerFailures&&canAssign(t)" class="offer-clock" [class.urgent]="t.offerFailures>=3">{{t.offerFailures}} {{french?'offre(s) sans succès':'unsuccessful offer(s)'}}</div>
  <form ngNativeValidate (ngSubmit)="assign(t)" *ngIf="canAssign(t)" class="assignment-form"><label>{{'assignDriver'|tr}}<select aria-label="{{'assignDriver'|tr}}" name="driver" [(ngModel)]="driverId" required><option [ngValue]="null">{{'selectDriver'|tr}}</option><option *ngFor="let d of assignmentOptions()" [ngValue]="d.driverId" [disabled]="!d.available">{{d.driverName}} · {{d.vehicle || ('noAssignedVehicle'|tr)}}<ng-container *ngIf="!d.capacityAvailable"> · {{'capacityConflict'|tr}} ({{d.passengersNeeded}}/{{d.vehicleCapacity}})</ng-container><ng-container *ngIf="d.conflictCount"> · {{'scheduleConflict'|tr}} ({{d.conflictCount}}, {{d.nextConflictAt | date:'h:mm a'}})</ng-container></option></select><small *ngIf="!assignmentOptions().length">{{i18n.language()==='fr'?'Aucun chauffeur en ligne':'No drivers online'}}</small></label><ion-button type="submit" [disabled]="api.busy() || !driverId || !isAssignmentAvailable(driverId)">{{t.driverId ? ('reassign'|tr) : ('assignDriver'|tr)}}</ion-button></form>
  <details class="route-editor"><summary (click)="beginRouteEdit($event,t)">{{'modifyRoute'|tr}}</summary><form ngNativeValidate (ngSubmit)="saveRoute(t)" *ngIf="editable(t)"><label>{{'pickup'|tr}}<select aria-label="{{'pickup'|tr}}" name="pickup" [(ngModel)]="route.pickupId"><option *ngFor="let l of api.locations()" [ngValue]="l.id">{{l.name}}</option></select></label><label *ngIf="route.stopPosition==='BEFORE_DESTINATION'">{{'destination'|tr}}<select aria-label="{{'destination'|tr}}" name="destination" [(ngModel)]="route.destinationId"><option *ngFor="let l of api.locations()" [ngValue]="l.id">{{l.name}}</option></select></label><label>{{'stopPlacement'|tr}}<select name="stopPlacement" [ngModel]="route.stopPosition" (ngModelChange)="setStopPosition($event)"><option value="BEFORE_DESTINATION">{{'stopBeforeDestination'|tr}}</option><option value="AFTER_DESTINATION">{{'stopAfterDestination'|tr}}</option></select></label><label>{{route.stopPosition==='AFTER_DESTINATION' ? ('newDestination'|tr) : ('extraStop'|tr)}}<select name="stopLocation" [(ngModel)]="route.stopLocationId"><option [ngValue]="null">{{'noExtraStop'|tr}}</option><option *ngFor="let l of stopLocations(t)" [ngValue]="l.id">{{l.name}}</option></select></label><p class="muted">{{route.stopPosition==='AFTER_DESTINATION' ? ('stopAfterHint'|tr) : ('stopBeforeHint'|tr)}}</p><label>{{'instructions'|tr}}<textarea name="routeNotes" [(ngModel)]="route.notes" maxlength="500" rows="2"></textarea></label><section class="route-preview" *ngIf="routePreview as q"><ng-container *ngIf="q.key===previewKey(t)">
 <div><strong>{{i18n.language()==='fr'?'Actuel':'Current'}}</strong><p>{{t.pickup.name}} → {{t.via?t.via.name+' → ':''}}{{t.destination.name}}</p><span>{{t.distanceKm|number:'1.0-2'}} km · {{i18n.formatCfa(t.fareXof)}}</span></div>
 <div><strong>{{i18n.language()==='fr'?'Proposé':'Proposed'}}</strong><p>{{proposedRoute()}}</p><span>{{q.distanceKm|number:'1.0-2'}} km · {{i18n.formatCfa(q.xofAmount)}}</span></div>
 </ng-container></section><ion-button type="submit" [disabled]="api.busy()">{{routePreview?.key===previewKey(t)?('saveChanges'|tr):(i18n.language()==='fr'?'Aperçu du trajet':'Preview route')}}</ion-button></form><p *ngIf="!editable(t)">{{'tripClosed'|tr}}</p></details>
  <details *ngIf="t.sharedGroupId" (toggle)="toggleItinerary($event,t)">
 <summary>{{'sharedItinerary'|tr}}</summary><ol><li *ngFor="let stop of groupStops"><strong>{{(stop.type==='PICKUP'?'pickupStop':stop.type==='VIA'?'extraStop':'dropoffStop')|tr}}</strong> · {{stop.locationName}} · {{stop.passengerName}}</li></ol></details>
 <trip-detail [trip]="t" /><trip-payments *ngIf="api.manager" (recorded)="api.refresh()" [tripId]="t.id" />
 <button *ngIf="canCancel(t)" type="button" class="cancel-trip" (click)="cancel(t)" [disabled]="api.busy()">
   <svg aria-hidden="true" width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round">
     <circle cx="12" cy="12" r="9.5"/><path d="m9 9 6 6m0-6-6 6"/>
   </svg>
   {{'cancelTrip'|tr}}
 </button>
 </ng-container></section></div><div class="confirm-backdrop" *ngIf="cancelTarget" (click)="cancelTarget=null"><section class="confirm-dialog" role="dialog" aria-modal="true" aria-labelledby="dispatcher-cancel-title" (click)="$event.stopPropagation()"><div class="confirm-dialog-icon"><ion-icon name="help-circle-outline" /></div><h2 id="dispatcher-cancel-title">{{'cancelTrip'|tr}}?</h2><p>{{'cancelConfirm'|tr}}</p><div class="confirm-dialog-actions"><button type="button" class="text-button" (click)="cancelTarget=null">{{'no'|tr}}</button><ion-button color="danger" (click)="confirmCancel()" [disabled]="api.busy()">{{'yes'|tr}}</ion-button></div></section></div>`})
export class Dispatcher {
 expired(date:string){return date<new Date().toISOString().slice(0,10)}
 get french(){return this.i18n.language()==='fr'}
 noticeKey(_:number,notice:{id:number}){return notice.id}
 toggleAssignment(event:Event){
   const input=event.target as HTMLInputElement;
   const enabled=input.checked;
   input.checked=!enabled;
   void this.api.act(()=>this.api.request('/trips/auto-assign','PUT',{enabled}),
     this.french?'Préférence enregistrée.':'Dispatch preference saved.');
 }
 dismissAssignment(id:number){
   void this.api.act(()=>this.api.request('/notifications/'+id+'/read','PUT'),'');
 }
 cancelTarget:Trip|null=null;
 assignmentOptions=signal<AssignmentOption[]>([]);private assignmentKey='';
 api=inject(Api);i18n=inject(I18n);activatedRoute=inject(ActivatedRoute);today=new Date();query=signal('');filter=signal('active');selectedId=signal<number|null>(null);label=statusLabel;driverId:number|null=null;managementPage=false;managementOpen=false;editingDriverId:number|null=null;vehicleDialogOpen=false;driverForm={firstName:'',lastName:'',email:'',phone:'',password:'',vehicle:''};vehicleForm={year:new Date().getFullYear(),make:'',model:'',color:'White',doors:'4 doors',seatbelts:4,wheelchairRamp:false};vehicleYears=Array.from({length:31},(_,i)=>new Date().getFullYear()-i);vehicleMakes=['Toyota','Ford','Mercedes-Benz','Renault','Hyundai','Kia','Nissan','Volkswagen','Chevrolet','Honda','Peugeot','Citroën','Dacia','Fiat','Isuzu','Mitsubishi','Suzuki','Tesla'];vehicleModels=['Hiace','Sprinter','Transit','Master','Staria','Carens','NV350','Crafter','ProAce','Ducato','Ranger','Hilux','Land Cruiser','Tucson','Santa Fe','Palisade','Explorer','Vito','Actros','Daily','Kangoo','Model Y'];vehicleColors=['White','Black','Silver','Gray','Blue','Red','Green','Yellow'];vehicleDoors=['2 doors','3 doors','4 doors','5 doors'];vehicleSeatbeltOptions=[2,4,5,6,7,8,9,10,12];
 route={pickupId:0,destinationId:0,viaId:null as number|null,stopLocationId:null as number|null,stopPosition:'BEFORE_DESTINATION',notes:'',version:0};
 pending=computed(()=>this.api.queuePage()?.pendingCount??0);active=computed(()=>this.api.queuePage()?.activeCount??0);
 completed=computed(()=>this.api.queuePage()?.completedTodayCount??0);
 filtered=computed(()=>this.api.trips());
 selected=computed<Trip|null>(()=>this.filtered().find(t=>t.id===this.selectedId())||this.filtered()[0]||null);
 private assignedKey='';
 private editingId:number|null=null;
 private now=signal(Date.now());
 private clock=effect(cleanup=>{
   if(!this.api.trips().some(t=>t.status==='ASSIGNED'&&t.offerUntil))return;
   this.now.set(Date.now());
   const timer=setInterval(()=>this.now.set(Date.now()),1000);
   cleanup(()=>clearInterval(timer));
 });
 seconds(t:Trip){return Math.min(60,Math.max(0,Math.ceil((Date.parse(t.offerUntil||'')-this.now())/1000)))}
 constructor(){effect(()=>{const t=this.selected();
   const current=t?t.id+':'+t.driverId:'';
   if(current!==this.assignedKey){
     this.assignedKey=current;
     this.driverId=t?.driverId??null;
   }
   if(this.itineraryOpen&&t?.sharedGroupId)void this.loadItinerary(t);if(t&&t.id!==this.editingId){this.groupStops=[];this.editingId=t.id;this.driverId=t.driverId;this.resetRoute(t)}const fleet=this.api.drivers().map(d=>`${d.id}:${d.vehicleId}:${d.onDuty}`).join(',');const key=t&&this.canAssign(t)?`${t.id}:${t.version}:${fleet}`:'';if(key!==this.assignmentKey){this.assignmentKey=key;this.assignmentOptions.set([]);if(t&&key)void this.loadAssignmentOptions(t.id,key)}});this.activatedRoute.url.subscribe(segments=>{this.managementPage=segments.some(segment=>segment.path==='drivers');this.managementOpen=this.managementPage})}
 async loadAssignmentOptions(id:number,key:string){try{const options=await this.api.request<AssignmentOption[]>(`/trips/${id}/assignment-options`);if(this.assignmentKey===key)this.assignmentOptions.set(options)}catch(e){if(this.assignmentKey===key)this.api.error.set(e instanceof Error?e.message:'Could not check driver availability.') }}
 select(t:Trip){this.selectedId.set(t.id);this.driverId=t.driverId;this.resetRoute(t)}
 groupStops:{type:string;locationName:string;passengerName:string}[]=[];
 private itineraryOpen=false;
 private itineraryRequest=0;
 toggleItinerary(event:Event,t:Trip){this.itineraryOpen=(event.target as HTMLDetailsElement).open;if(this.itineraryOpen)void this.loadItinerary(t)}
 private async loadItinerary(t:Trip){
   const request=++this.itineraryRequest;
   try{const stops=await this.api.request<typeof this.groupStops>('/trips/'+t.id+'/shared-itinerary');
     if(request===this.itineraryRequest&&this.selected()?.id===t.id)this.groupStops=stops;
   }catch(e){if(request===this.itineraryRequest)this.api.error.set(String(e))}
 }
 attentionReason(t:Trip){
   const labels:Record<string,string>=this.i18n.language()==='fr'
     ?{timeout:'Offres sans succès',refund:'Remboursement à vérifier',released:'À réattribuer',overdue:'Prise en charge en retard',notification:'Notification à vérifier'}
     :{timeout:'Unanswered or declined offers',refund:'Refund to review',released:'Released to dispatch',overdue:'Pickup overdue',notification:'Check notification delivery'};
   return this.api.queuePage()?.attentionReasons?.[t.id]?.split(',').map(code=>labels[code]).join(' · ');
 }
 applyQueueFilters(){void this.api.setQueueRequest({page:0,status:this.filter(),search:this.query().trim()})}
 setQueuePage(page:number){const total=this.api.queuePage()?.totalPages??0;if(page<0||page>=total)return;void this.api.setQueueRequest({page})}
 changeQueueSize(size:number){void this.api.setQueueRequest({page:0,size:Number(size)})}
 editable(t:Trip){return isActive(t)}
 canAssign(t:Trip){return ['REQUESTED','ASSIGNED'].includes(t.status)}
 isAssignmentAvailable(driverId:number){return this.assignmentOptions().some(d=>d.driverId===driverId&&d.available)}
 canCancel(t:Trip){return isActive(t)&&!['BOARDING','IN_TRANSIT'].includes(t.status)}
 resetRoute(t:Trip){this.ensureTripLocations(t);this.route={pickupId:t.pickup.id,destinationId:t.destination.id,viaId:t.via?.id||null,stopLocationId:t.via?.id||null,stopPosition:'BEFORE_DESTINATION',notes:t.dispatchNotes,version:t.version}}
 setStopPosition(position:string){this.route.stopPosition=position;this.route.stopLocationId=null}
 stopLocations(t:Trip){return this.api.locations().filter(l=>l.id!==this.route.pickupId&&l.id!==this.route.destinationId&&(this.route.stopPosition!=='AFTER_DESTINATION'||l.id!==t.via?.id))}
 private ensureTripLocations(t:Trip){const tripLocations=[t.pickup,t.destination,t.via].filter((location):location is NonNullable<typeof location>=>!!location);this.api.locations.update(locations=>{const ids=new Set(locations.map(location=>location.id));return [...locations,...tripLocations.filter(location=>!ids.has(location.id))]})}
 beginRouteEdit(e:Event,t:Trip){if(!(e.currentTarget as HTMLElement).parentElement?.hasAttribute('open'))this.resetRoute(t)}
 assign(t:Trip){if(!this.assignmentOptions().some(d=>d.driverId===this.driverId&&d.available)){this.api.error.set(this.i18n.text('driverUnavailable'));return}this.api.act(()=>this.api.request('/trips/'+t.id+'/assignment','PUT',{driverId:this.driverId,version:t.version}),'Driver assigned. Waiting for acceptance.')}
 routePreview:{key:string;distanceKm:number;usdCents:number;xofAmount:number}|null=null;
 routePayload(){
   const form=this.route;
   const append=form.stopPosition==='AFTER_DESTINATION' && form.stopLocationId!==null;
   return {pickupId:form.pickupId,destinationId:append?form.stopLocationId!:form.destinationId,
     viaId:append?form.destinationId:form.stopLocationId,notes:form.notes,version:form.version};
 }
 previewKey(trip:Trip){return JSON.stringify([trip.id,trip.version,this.routePayload()])}
 proposedRoute(){const r=this.routePayload();return [r.pickupId,r.viaId,r.destinationId].filter(id=>id!=null).map(id=>this.api.locations().find(l=>l.id===id)?.name).join(' → ')}
 async saveRoute(t:Trip){
   const key=this.previewKey(t);
   const result:{trip?:Trip}={};
   const payload=this.routePayload();
   if(this.routePreview?.key!==key){
     try {
       const quote=await this.api.request<{distanceKm:number;usdCents:number;xofAmount:number}>('/trips/'+t.id+'/route/preview','POST',payload);
       this.routePreview={key,...quote};
     }catch(e){this.api.error.set(e instanceof Error?e.message:this.i18n.text('couldNotLoad'))}
     return;
   }
   const confirmed={...payload,expectedCents:this.routePreview.usdCents,expectedXof:this.routePreview.xofAmount};
   this.routePreview=null;
   const saved=await this.api.act(async()=>{const updated=await this.api.request<Trip>('/trips/'+t.id+'/route','PUT',confirmed);result.trip=updated;if(this.selected()?.id===updated.id)this.resetRoute(updated)},this.i18n.text('routeAndFareUpdated'));if(saved&&result.trip){const latest=result.trip;this.api.trips.update(items=>items.map(item=>item.id===latest.id?latest:item))}}
 cancel(t:Trip){this.cancelTarget=t}
 confirmCancel(){const t=this.cancelTarget;if(!t)return;this.cancelTarget=null;this.api.act(()=>this.api.request('/trips/'+t.id+'/status','PUT',{status:'CANCELLED',version:t.version}),'Trip cancelled.')}
 initials(name:string){return name.split(' ').map(n=>n[0]).join('').slice(0,2).toUpperCase()}
 newDriver(){this.editingDriverId=null;this.driverForm={firstName:'',lastName:'',email:'',phone:'',password:'',vehicle:''}}
 editDriver(driver:User){const name=driver.name.trim().split(/\s+/),firstName=name.shift()||'',lastName=name.join(' ');this.editingDriverId=driver.id;this.driverForm={firstName,lastName,email:driver.email||'',phone:driver.phone||'',password:'',vehicle:driver.vehicle||''};this.managementOpen=true}
 saveDriver(){const form={name:`${this.driverForm.firstName.trim()} ${this.driverForm.lastName.trim()}`.trim(),email:this.driverForm.email.trim(),phone:this.driverForm.phone.trim(),vehicle:this.driverForm.vehicle.trim()};const work=()=>this.editingDriverId?this.api.request('/drivers/'+this.editingDriverId,'PUT',{...form,...(this.driverForm.password?{password:this.driverForm.password}:{})}):this.api.request('/drivers','POST',{...form,password:this.driverForm.password});this.api.act(work,this.editingDriverId?'Driver updated.':'Driver registered.').then(ok=>{if(ok)this.newDriver()})}
 openVehicleDialog(){this.vehicleDialogOpen=true}
 closeVehicleDialog(){if(!this.api.busy())this.vehicleDialogOpen=false}
 formatVehicle(v:Vehicle){return `${v.year} ${v.make} ${v.model} · ${v.color}`}
 vehicleDetails(v:Vehicle){return `${v.doors} · ${v.seatbelts} ${this.i18n.text('seatbelts')}${v.wheelchairRamp?' · '+this.i18n.text('wheelchairRampShort'):''}`}
 selectedVehicle(){return this.api.vehicles().find(v=>this.formatVehicle(v)===this.driverForm.vehicle)}
 clearVehicle(){this.driverForm.vehicle=''}
 saveVehicle(){const form={year:Number(this.vehicleForm.year),make:this.vehicleForm.make,model:this.vehicleForm.model,color:this.vehicleForm.color,doors:this.vehicleForm.doors,seatbelts:Number(this.vehicleForm.seatbelts),wheelchairRamp:this.vehicleForm.wheelchairRamp};this.api.act(async()=>{const created=await this.api.request<Vehicle>('/vehicles','POST',form);this.driverForm.vehicle=this.formatVehicle(created)},'Vehicle added.').then(ok=>{if(ok){this.vehicleDialogOpen=false;this.vehicleForm={year:new Date().getFullYear(),make:'',model:'',color:'White',doors:'4 doors',seatbelts:4,wheelchairRamp:false}}})}
}
