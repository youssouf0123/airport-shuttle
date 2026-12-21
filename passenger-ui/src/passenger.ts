import {Phone} from './phone';
import { SafetyActions } from './safety';
import { ElementRef, ViewChild, Component, inject, computed, signal, effect } from '@angular/core';
import { ActivatedRoute } from '@angular/router';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { IonButton, IonIcon, IonSegment, IonSegmentButton, IonLabel } from '@ionic/angular/standalone';
import { Api, Trip, PlaceSuggestion, HistoryPage, HistoryTrip, FareQuote, isActive, statusLabel } from './api';
import { I18n, TranslatePipe, MoneyPipe, StatusPipe } from './i18n';
import { TripMap } from './map';
import { TripDetail } from './trip-detail';
@Component({selector:'passenger-view',styleUrls:['./checkout.css'],standalone:true,imports:[SafetyActions,CommonModule,FormsModule,IonButton,IonIcon,IonSegment,IonSegmentButton,IonLabel,TripMap,TripDetail,TranslatePipe,MoneyPipe,StatusPipe],template:`
 <dialog #payment class="checkout" aria-labelledby="checkout-title" (cancel)="api.busy() && $event.preventDefault()">
  <h2 id="checkout-title">{{frPay?'Comment souhaitez-vous payer ?':'How would you like to pay?'}}</h2>
  <div class="checkout-total"><span>{{frPay?'Total estimé':'Estimated total'}} · {{rideCount}} {{rideCount===1?(frPay?'trajet':'ride'):(frPay?'trajets':'rides')}}</span><strong>{{i18n.formatCfa(total)}}</strong></div>
  <label *ngFor="let m of methods">
   <input type="radio" name="checkout-method" [value]="m.id" [(ngModel)]="method" [disabled]="!enabledMethods.includes(m.id)||api.busy()">
   {{m.id==='CASH'&&frPay?'Espèces':m.label}}
   <small *ngIf="!enabledMethods.includes(m.id)">{{frPay?'Indisponible':'Unavailable'}}</small>
  </label>
  <p *ngIf="method==='CASH'">{{frPay?'Payez le chauffeur en espèces avant le départ de chaque trajet.':'Pay the driver in cash at pickup before each ride starts.'}}</p>
  <p *ngIf="method!=='CASH'">{{frPay?'Autorisez le paiement sur la page du prestataire. Votre réservation sera envoyée après confirmation.':'Authorize payment on the provider’s page. Your ride will be requested only after payment is verified.'}}</p>
  <p role="alert" *ngIf="api.error()">{{api.error()}}</p>
  <div class="checkout-actions"><button type="button" [disabled]="api.busy()" (click)="payment.close()">{{frPay?'Annuler':'Cancel'}}</button>
  <button class="confirm" type="button" [disabled]="api.busy()||!enabledMethods.includes(method)" (click)="confirmBooking()">{{method==='CASH'?(frPay?'Confirmer les espèces':'Confirm cash'):(frPay?'Continuer le paiement':'Continue to payment')}}</button></div>
 </dialog>
 <section class="checkout-notice" *ngIf="checkoutInfo" role="status">
  {{checkoutInfo}}
  <a *ngIf="resume" [href]="resume">{{frPay?'Reprendre le paiement':'Resume payment'}}</a>
  <button *ngIf="pendingId" [disabled]="api.busy()" (click)="verifyPayment()">{{frPay?'Vérifier le paiement':'Check payment'}}</button>
 </section>
 <section class="v2-home" *ngIf="tab()==='home'"><div class="v2-map"><trip-map /></div><div class="v2-home-panel" [class.expanded]="searchExpanded"><button *ngIf="searchExpanded" class="v2-close" aria-label="Close destination search" (click)="searchExpanded=false"><ion-icon name="close-outline"/></button><p *ngIf="!searchExpanded">{{frPay?'Où allez-vous,':'Where are you going,'}} {{api.user()?.name?.split(' ')?.[0]}}?</p><button *ngIf="!searchExpanded" class="v2-search" (click)="searchExpanded=true;focused='pickup'"><ion-icon name="search-outline"/><span>{{frPay?'Choisir une destination':'Where are you going?'}}</span><span class="v2-now" (click)="$event.stopPropagation();startScheduling()"><ion-icon name="calendar-outline"/>{{pickupNow?(frPay?'Maintenant':'Now'):(frPay?'Programmer':'Schedule')}}</span></button><ng-container *ngIf="searchExpanded"><label>{{frPay?'Départ':'Pickup'}}<input [(ngModel)]="pickupQuery" name="v2Pickup" (ngModelChange)="searchPlaces($event,'pickup')" autocomplete="off" placeholder="{{frPay?'Ajouter le départ':'Add pickup'}}"><div class="place-suggestions" *ngIf="focused==='pickup'&&suggestions.length"><button type="button" *ngFor="let place of suggestions" (click)="choosePlace(place,'pickup')">{{place.name}}<small>{{place.detail}}</small></button></div></label><label>{{frPay?'Destination':'Destination'}}<input [(ngModel)]="destinationQuery" name="v2Destination" (ngModelChange)="searchPlaces($event,'destination')" autocomplete="off" placeholder="{{frPay?'Où allez-vous ?':'Where to?'}}"><div class="place-suggestions" *ngIf="focused==='destination'&&suggestions.length"><button type="button" *ngFor="let place of suggestions" (click)="choosePlace(place,'destination')">{{place.name}}<small>{{place.detail}}</small></button></div></label><button class="v2-continue" [disabled]="!booking.pickupId||!booking.destinationId||booking.pickupId===booking.destinationId" (click)="searchExpanded=false;selectTab('book')">{{frPay?'Continuer':'Continue'}}</button></ng-container><p class="v2-eta-note">{{frPay?'Estimation de prise en charge affichée lorsque le chauffeur partage une position récente.':'Pickup estimates appear when a nearby driver has a recent shared location.'}}</p></div></section>
 <div class="page-heading" *ngIf="tab()!=='home'"><button type="button" class="v2-back" (click)="selectTab('home')">‹ {{frPay?'Accueil':'Home'}}</button><div><div class="eyebrow">{{'passenger'|tr|uppercase}}</div><h1>{{tab()==='book'?(frPay?'Book a ride':'Book a ride'):tab()==='history'?('history'|tr):('myRides'|tr)}}</h1></div><ion-button *ngIf="tab()==='book'" fill="outline" (click)="notifications()" [disabled]="api.busy()"><ion-icon slot="start" name="notifications-outline" />{{'arrivalAlerts'|tr}}</ion-button></div>
 <ion-segment *ngIf="tab()!=='home'" [value]="tab()" (ionChange)="selectTab($any($event.detail.value))"><ion-segment-button value="book"><ion-label>{{'booking'|tr}}</ion-label></ion-segment-button><ion-segment-button value="live"><ion-label>{{'myRides'|tr}} ({{active().length}})</ion-label></ion-segment-button><ion-segment-button value="history"><ion-label>{{'history'|tr}}</ion-label></ion-segment-button></ion-segment>
 <div class="arrival-notice" *ngFor="let n of unread()"><ion-icon name="notifications-outline" /><span>{{n.message}}</span><button class="icon-button" aria-label="Dismiss arrival alert" (click)="read(n.id)"><ion-icon name="close-outline" /></button></div>
 <div class="booking-grid" *ngIf="tab()==='book'">
  <form class="booking-form" ngNativeValidate (ngSubmit)="book()"><h2>{{'wherePickup'|tr}}</h2>
   <label>{{'pickupSpot'|tr}}<input aria-label="{{'pickupSpot'|tr}}" name="pickupSearch" [(ngModel)]="pickupQuery" (ngModelChange)="searchPlaces($event,'pickup')" autocomplete="off" required><div class="place-suggestions" *ngIf="focused==='pickup' && suggestions.length"><button type="button" *ngFor="let place of suggestions" (click)="choosePlace(place,'pickup')">{{place.name}}<small>{{place.detail}}</small></button></div></label>
   <p class="field-detail">{{pickup()?.detail}}</p>
   <label>{{'destination'|tr}}<input aria-label="{{'destination'|tr}}" name="destinationSearch" [(ngModel)]="destinationQuery" (ngModelChange)="searchPlaces($event,'destination')" autocomplete="off" required><div class="place-suggestions" *ngIf="focused==='destination' && suggestions.length"><button type="button" *ngFor="let place of suggestions" (click)="choosePlace(place,'destination')">{{place.name}}<small>{{place.detail}}</small></button></div></label>
   <label>{{'bookingPattern'|tr}}<select name="bookingKind" [(ngModel)]="bookingKind"><option value="SINGLE">{{'oneWay'|tr}}</option><option value="ROUND_TRIP">{{'roundTrip'|tr}}</option><option value="RECURRING">{{'recurring'|tr}}</option></select></label>
   <div class="form-row"><label>{{'flightNumber'|tr}} <span class="optional">{{'optional'|tr}}</span><input name="flight" [(ngModel)]="booking.flight" placeholder="e.g. DL 204" maxlength="20"></label><div class="pickup-time">
    <div><label for="pickupAt">{{'pickupDate'|tr}}</label>
     <button type="button" (click)="useNow()" [attr.aria-pressed]="pickupNow">{{frPay?'Maintenant':'Now'}}</button>
    </div>
    <input id="pickupAt" name="pickupAt" type="datetime-local" [ngModel]="pickupAt" (ngModelChange)="schedulePickup($event)" (focus)="editingTime=true" (blur)="editingTime=false" required>
   </div></div>
   <div class="form-row" *ngIf="bookingKind==='ROUND_TRIP'"><label>{{'returnFlight'|tr}} <span class="optional">{{'optional'|tr}}</span><input name="returnFlight" [(ngModel)]="returnFlight" maxlength="20"></label><label>{{'returnDate'|tr}}<input name="returnAt" type="datetime-local" [(ngModel)]="returnAt" [min]="pickupAt" required></label></div>
   <div class="form-row" *ngIf="bookingKind==='RECURRING'"><label>{{'repeatFrequency'|tr}}<select name="frequency" [(ngModel)]="frequency"><option value="DAILY">{{'daily'|tr}}</option><option value="WEEKLY">{{'weekly'|tr}}</option></select></label><label>{{'repeatUntil'|tr}}<input name="repeatUntil" type="date" [(ngModel)]="repeatUntil" required></label></div>
   <hr><h2>{{'whoComing'|tr}}</h2>
   <div class="form-row"><label>{{'passengers'|tr}}<input name="passengers" type="number" [(ngModel)]="booking.passengers" min="1" max="8" required></label><label>{{'luggage'|tr}}<input name="bags" type="number" [(ngModel)]="booking.bags" min="0" max="12" required></label></div>
   <label>{{'rideType'|tr}}<select name="rideType" [(ngModel)]="booking.rideType" (ngModelChange)="refreshFareQuote()"><option value="REGULAR">{{'regularRide'|tr}}</option><option value="SHARED">{{'sharedRide'|tr}}</option></select></label>
   <label>{{'pickupNotes'|tr}} <span class="optional">{{'optional'|tr}}</span><textarea name="notes" [(ngModel)]="booking.notes" maxlength="500" placeholder="{{'pickupPlaceholder'|tr}}" rows="2"></textarea></label><p class="ride-type-note">{{(booking.rideType==='SHARED'?'sharedRideNote':'regularRideNote')|tr}}</p>
   <section class="v2-ride-choices" *ngIf="fareQuote()"><h2>{{frPay?'Choisissez votre véhicule':'Choose your vehicle'}}</h2><div class="v2-vehicle-grid"><button type="button" *ngFor="let option of vehicleOptions" [class.selected]="vehicleClass===option.id" (click)="vehicleClass=option.id"><strong>{{frPay?option.fr:option.label}}</strong><small>{{frPay?option.detailFr:option.detail}}</small><b>{{fareQuote()?.usdCents|money:fareQuote()?.xofAmount}}</b><small>{{frPay?'Estimation de prise en charge indisponible':'Pickup estimate unavailable'}}</small></button></div><p class="v2-price-note">{{frPay?'Le tarif actuel est identique pour chaque catégorie.':'Current fare calculation is the same for each category.'}}</p></section>
   <div class="fare"><span>{{'estimatedFare'|tr}}</span><strong *ngIf="fareQuote() as quote">{{quote.usdCents | money:quote.xofAmount}}</strong><strong *ngIf="quoteLoading">{{'calculatingFare'|tr}}</strong><strong *ngIf="!quoteLoading && !fareQuote()">—</strong></div><small class="fx-attribution"><a href="https://www.exchangerate-api.com" target="_blank" rel="noopener">{{'rateAttribution'|tr}}</a></small>
   <ion-button type="submit" expand="block" [disabled]="api.busy() || !api.online()">{{api.busy() ? ('requesting'|tr) : ('requestRide'|tr)}}<ion-icon slot="end" name="arrow-forward-outline" /></ion-button>
  </form>
  <section class="booking-map"><trip-map [pickup]="pickup()" [destination]="destination()" /><div class="map-foot"><span><ion-icon name="location-outline" />{{pickup()?.name}}</span><ion-icon name="arrow-forward-outline" /><span>{{destination()?.name}}</span></div></section>
 </div>
 <section *ngIf="tab()==='history'" class="history-area"><div class="history-filters"><label>{{'search'|tr}}<input [(ngModel)]="historySearch" (ngModelChange)="historySearchChanged()" placeholder="{{'historySearchTrip'|tr}}"></label><label>{{'status'|tr}}<select [(ngModel)]="historyStatus" (ngModelChange)="loadHistory(0)"><option value="COMPLETED">{{'completedStatus'|tr}}</option><option value="CANCELLED">{{'cancelledStatus'|tr}}</option><option value="ALL">{{'allHistoryStatuses'|tr}}</option></select></label><label>{{'dateFrom'|tr}}<input type="date" [(ngModel)]="historyFrom" (ngModelChange)="loadHistory(0)"></label><label>{{'dateTo'|tr}}<input type="date" [(ngModel)]="historyTo" (ngModelChange)="loadHistory(0)"></label><label>{{'rowsPerPage'|tr}}<select [(ngModel)]="historySize" (ngModelChange)="loadHistory(0)"><option [ngValue]="5">5</option><option [ngValue]="10">10</option><option [ngValue]="20">20</option></select></label></div><div class="history-layout"><div><div class="history-list"><button class="history-row" *ngFor="let row of historyResult?.content" [class.selected]="historySelected?.trip?.id===row.trip.id" (click)="historySelected=row"><div><strong>AS-{{row.trip.id}}</strong><span class="status" [attr.data-status]="row.trip.status">{{row.trip.status|status}}</span></div><strong>{{row.trip.pickup.name}} → {{row.trip.destination.name}}</strong><small>{{row.trip.pickupAt|date:'MMM d, y · h:mm a'}}</small><small>{{row.trip.driverName||''}} · {{row.trip.fareCents|money:row.trip.fareXof}}</small></button><div class="empty compact" *ngIf="!historyLoading && !historyResult?.content?.length">{{'historyEmpty'|tr}}</div></div><div class="history-pager"><button (click)="loadHistory(historyPage-1)" [disabled]="historyPage===0 || historyLoading">{{'previous'|tr}}</button><span>{{historyPage+1}} / {{historyMaxPages}}</span><button (click)="loadHistory(historyPage+1)" [disabled]="historyPage+1>=historyMaxPages || historyLoading">{{'nextPage'|tr}}</button></div></div><section class="history-detail" *ngIf="historySelected as row; else passengerHistoryHint"><div class="tracking-heading"><div><span class="eyebrow">AS-{{row.trip.id}}</span><h2>{{row.trip.status|status}}</h2></div></div><trip-map [trip]="row.trip"/><trip-detail [trip]="row.trip"/><section class="rating-card" *ngIf="row.trip.status==='COMPLETED' && row.trip.driverId"><h3>{{row.ratingScore ? ('yourRating'|tr) : ('rateDriver'|tr)}}</h3><ng-container *ngIf="row.ratingScore; else ratingForm"><div class="rating-stars">{{'★'.repeat(row.ratingScore)}}<span>{{row.ratingScore}} / 5</span></div><p *ngIf="row.ratingComment">{{row.ratingComment}}</p></ng-container><ng-template #ratingForm><div class="rating-stars"><button type="button" *ngFor="let score of ratingChoices" (click)="ratingDraft=score" [class.selected]="score<=ratingDraft" [attr.aria-label]="score+' stars'">★</button></div><label>{{'ratingComment'|tr}}<textarea [(ngModel)]="ratingComment" maxlength="1000" rows="3"></textarea></label><button class="primary-action" type="button" (click)="submitRating(row)" [disabled]="api.busy()">{{'submitRating'|tr}}</button></ng-template></section><button class="view-receipt-button" *ngIf="row.trip.status==='COMPLETED'" type="button" (click)="receiptTrip=row.trip">{{'viewReceipt'|tr}}<ion-icon name="receipt-outline"/></button></section><ng-template #passengerHistoryHint><div class="history-detail">{{'selectHistoryTrip'|tr}}</div></ng-template></div></section>
 <ng-container *ngIf="tab()==='live'">
  <div class="trip-workspace" *ngIf="visible().length; else noTrips">
   <aside class="trip-list"><button class="trip-row" *ngFor="let t of visible()" [class.selected]="selected()?.id===t.id" (click)="selectedId.set(t.id)"><div><span class="reference">AS-{{t.id.toString().padStart(4,'0')}}</span><span class="status" [attr.data-status]="t.status">{{t.status|status}}</span></div><strong>{{t.pickup.name}}</strong><span>{{'to'|tr}} {{t.destination.name}}</span><small>{{t.pickupAt | date:'EEE, MMM d · h:mm a'}}</small></button></aside>
   <section *ngIf="selected() as t" class="selected-trip"><div class="tracking-heading"><div><h2>{{t.viaArrived&&!t.viaCompleted ? ('arrivedAtStop'|tr) : t.status|status}}</h2><p *ngIf="t.etaMinutes !== null && fresh(t) && ['EN_ROUTE','ARRIVING'].includes(t.status)">{{t.etaMinutes}} {{'minutesToPickup'|tr}}</p><p *ngIf="t.locationAt && !fresh(t)">{{'lastLocationAt'|tr}} {{t.locationAt | date:'h:mm a'}}</p><p *ngIf="!t.locationAt">{{t.driverName ? ('locationAppears'|tr) : ('findingDriver'|tr)}}</p></div></div><div class="checkout-notice" *ngIf="t.paymentMethod==='CASH'">{{frPay?'Espèces':'Cash'}} · {{(t.balanceXof??t.fareXof)>0?(frPay?'À payer au chauffeur avant le départ':'Pay the driver before departure'):(frPay?'Paiement reçu':'Payment received')}}</div><ride-actions *ngIf="['ACCEPTED','EN_ROUTE','ARRIVING','BOARDING','IN_TRANSIT'].includes(t.status)" [tripId]="t.id"/><trip-map [trip]="t" /><trip-detail [trip]="t" [allowCall]="true" /><details class="route-editor passenger-route-editor" *ngIf="canModify(t)"><summary (click)="beginPassengerEdit($event,t)">{{'modifyRide'|tr}}</summary><form ngNativeValidate (ngSubmit)="savePassengerEdit(t)"><label>{{'pickup'|tr}}<select name="passengerPickup" [(ngModel)]="passengerRoute.pickupId"><option *ngFor="let l of api.locations()" [ngValue]="l.id">{{l.name}}</option></select></label><label *ngIf="passengerRoute.stopPosition==='BEFORE_DESTINATION'">{{'destination'|tr}}<select name="passengerDestination" [(ngModel)]="passengerRoute.destinationId"><option *ngFor="let l of api.locations()" [ngValue]="l.id">{{l.name}}</option></select></label><label>{{'stopPlacement'|tr}}<select name="stopPlacement" [ngModel]="passengerRoute.stopPosition" (ngModelChange)="setStopPosition($event)"><option value="BEFORE_DESTINATION">{{'stopBeforeDestination'|tr}}</option><option value="AFTER_DESTINATION">{{'stopAfterDestination'|tr}}</option></select></label><label>{{passengerRoute.stopPosition==='AFTER_DESTINATION' ? ('newDestination'|tr) : ('extraStop'|tr)}}<select name="stopLocation" [(ngModel)]="passengerRoute.stopLocationId"><option [ngValue]="null">{{'noExtraStop'|tr}}</option><option *ngFor="let l of stopLocations(t)" [ngValue]="l.id">{{l.name}}</option></select></label><p class="muted">{{passengerRoute.stopPosition==='AFTER_DESTINATION' ? ('stopAfterHint'|tr) : ('stopBeforeHint'|tr)}}</p><label>{{'pickupNotes'|tr}}<textarea name="passengerNotes" [(ngModel)]="passengerRoute.notes" maxlength="500" rows="2"></textarea></label><section class="route-preview" *ngIf="routePreview as q"><ng-container *ngIf="q.key===previewKey(t)">
 <div><strong>{{i18n.language()==='fr'?'Actuel':'Current'}}</strong><p>{{t.pickup.name}} → {{t.via?t.via.name+' → ':''}}{{t.destination.name}}</p><span>{{t.distanceKm|number:'1.0-2'}} km · {{i18n.formatCfa(t.fareXof)}}</span></div>
 <div><strong>{{i18n.language()==='fr'?'Proposé':'Proposed'}}</strong><p>{{proposedRoute()}}</p><span>{{q.distanceKm|number:'1.0-2'}} km · {{i18n.formatCfa(q.xofAmount)}}</span></div>
 </ng-container></section><ion-button type="submit" [disabled]="api.busy()">{{routePreview?.key===previewKey(t)?('saveChanges'|tr):(i18n.language()==='fr'?'Aperçu du trajet':'Preview route')}}</ion-button></form></details><button class="view-receipt-button" type="button" (click)="receiptTrip=t">{{'viewFareDetails'|tr}}<ion-icon name="receipt-outline"/></button>
    <div class="actions"><a *ngIf="t.status==='COMPLETED'" class="download-link" [href]="'/api/trips/'+t.id+'/receipt?workspace=PASSENGER&language='+i18n.language()"><ion-icon name="download-outline" />{{'downloadReceipt'|tr}}</a><ion-button *ngIf="cancellable(t)" color="danger" fill="outline" (click)="cancel(t)" [disabled]="api.busy()">{{'cancelRide'|tr}}</ion-button></div>
   </section>
  </div>
  <ng-template #noTrips><div class="empty"><ion-icon name="car-outline" /><h2>{{tab()==='history' ? ('noPastTrips'|tr) : ('noUpcoming'|tr)}}</h2><ion-button (click)="tab.set('book')">{{'bookRide'|tr}}</ion-button></div></ng-template>
 </ng-container><div class="receipt-backdrop" *ngIf="receiptTrip as receipt" (click)="receiptTrip=null"><section class="receipt-dialog" role="dialog" aria-modal="true" aria-labelledby="receipt-title" (click)="$event.stopPropagation()"><header class="receipt-dialog-header"><div><span class="eyebrow">AS-{{receipt.id.toString().padStart(4,'0')}}</span><h2 id="receipt-title">{{receipt.status==='COMPLETED' ? ('receipt'|tr) : ('fareDetails'|tr)}}</h2></div><div class="receipt-header-actions"><button *ngIf="receipt.status==='COMPLETED'" type="button" class="receipt-download" (click)="downloadReceipt(receipt)" [disabled]="receiptDownloading"><ion-icon name="download-outline"/>{{receiptDownloading ? ('downloading'|tr) : ('downloadReceipt'|tr)}}</button><button type="button" class="icon-button" (click)="receiptTrip=null" aria-label="Close receipt"><ion-icon name="close-outline"/></button></div></header><div class="receipt-paper"><div class="receipt-brand"><span class="brand-symbol"><ion-icon name="airplane-outline"/></span><div><strong>Airport Shuttle</strong><small>{{receipt.status==='COMPLETED' ? ('receipt'|tr) : ('fareDetails'|tr)}}</small></div></div><div class="receipt-pair"><span>{{'passenger'|tr}}</span><strong>{{receipt.passengerName}}</strong></div><div class="receipt-pair"><span>{{'pickup'|tr}}</span><strong>{{receipt.pickup.name}}</strong></div><div class="receipt-pair" *ngIf="receipt.via"><span>{{'extraStop'|tr}}</span><strong>{{receipt.via.name}}</strong></div><div class="receipt-pair"><span>{{'destination'|tr}}</span><strong>{{receipt.destination.name}}</strong></div><div class="receipt-pair"><span>{{'pickupDate'|tr}}</span><strong>{{receipt.pickupAt|date:'MMM d, y · h:mm a'}}</strong></div><div class="receipt-pair"><span>{{'distanceTravelled'|tr}}</span><strong><ng-container *ngIf="receipt.distanceKm!==null; else noReceiptDistance">{{receipt.distanceKm|number:'1.1-2'}} km</ng-container><ng-template #noReceiptDistance>—</ng-template></strong></div><div class="receipt-pair" *ngIf="receipt.distanceKm!==null"><span>{{'ratePerKilometer'|tr}}</span><strong>USD {{(receipt.fareRateCentsPerKm/100)|number:'1.2-2'}} / km</strong></div><div class="receipt-pair" *ngIf="receipt.distanceKm!==null"><span>{{'fareCalculation'|tr}}</span><strong>{{fareCalculation(receipt)}}</strong></div><div class="receipt-pair" *ngIf="receipt.distanceKm===null"><span>{{'fareBreakdown'|tr}}</span><strong>{{'legacyFareNote'|tr}}</strong></div><div class="receipt-pair"><span>{{'exchangeRate'|tr}}</span><strong>1 USD = {{i18n.formatCfa(receipt.usdToXof)}}</strong></div><div class="receipt-pair"><span>{{'fareInUsd'|tr}}</span><strong>USD {{receipt.fareCents/100|number:'1.2-2'}}</strong></div><div class="receipt-total"><span>{{'totalFare'|tr}}</span><strong>{{receipt.fareCents|money:receipt.fareXof}}</strong></div><div class="receipt-pair" *ngFor="let entry of receiptPayments"><span>{{entry.kind}} · {{entry.status}}</span><strong>{{i18n.formatCfa(entry.amountXof)}}</strong></div><p class="receipt-disclaimer" *ngIf="!receiptPayments.length">{{'receiptDisclaimer'|tr}}</p><small class="receipt-attribution"><a href="https://www.exchangerate-api.com" target="_blank" rel="noopener">{{'rateAttribution'|tr}}</a></small></div></section></div><div class="confirm-backdrop" *ngIf="cancelTarget" (click)="cancelTarget=null"><section class="confirm-dialog" role="dialog" aria-modal="true" aria-labelledby="passenger-cancel-title" (click)="$event.stopPropagation()"><div class="confirm-dialog-icon"><ion-icon name="help-circle-outline" /></div><h2 id="passenger-cancel-title">{{'cancelRide'|tr}}?</h2><p>{{'cancelRideConfirm'|tr}}</p><div class="confirm-dialog-actions"><button type="button" class="text-button" (click)="cancelTarget=null">{{'no'|tr}}</button><ion-button color="danger" (click)="confirmCancel()" [disabled]="api.busy()">{{'yes'|tr}}</ion-button></div></section></div>`})
export class Passenger {
 phone=inject(Phone);
 api=inject(Api);i18n=inject(I18n);tab=signal('home');searchExpanded=false;vehicleClass='standard';vehicleOptions=[{id:'standard',label:'Standard',fr:'Standard',detail:'Sedan or RAV4',detailFr:'Berline ou RAV4'},{id:'comfort',label:'Comfort',fr:'Confort',detail:'Large SUV',detailFr:'Grand SUV'},{id:'van',label:'Van',fr:'Minivan',detail:'Minivan',detailFr:'Mini-fourgonnette'}];selectedId=signal<number|null>(null);label=statusLabel;cancelTarget:Trip|null=null;historySearch='';historyStatus='COMPLETED';historyFrom='';historyTo='';historyPage=0;historySize=5;historyResult:HistoryPage|null=null;historySelected:HistoryTrip|null=null;historyLoading=false;ratingDraft=5;ratingComment='';ratingChoices=[1,2,3,4,5];bookingKind='SINGLE';frequency='WEEKLY';returnFlight='';returnAt='';repeatUntil='';private historyTimer?:ReturnType<typeof setTimeout>;private historyRequestId=0;
 booking={pickupId:1,destinationId:4,flight:'',passengers:1,bags:1,notes:'',rideType:'REGULAR'};passengerRoute={pickupId:0,destinationId:0,viaId:null as number|null,stopLocationId:null as number|null,stopPosition:'BEFORE_DESTINATION',notes:'',version:0};pickupQuery='';destinationQuery='';suggestions:PlaceSuggestion[]=[];focused='';private searchTimer?:ReturnType<typeof setTimeout>;private pendingBooking?:{fingerprint:string,keys:string[]};fareQuote=signal<FareQuote|null>(null);quoteLoading=false;private receiptSnapshot:Trip|null=null;
 receiptPayments:{kind:string;amountXof:number;status:string}[]=[];
 set receiptTrip(trip:Trip|null){
   this.receiptSnapshot=trip;this.receiptPayments=[];
   if(trip)void this.loadReceipt(trip);
 }
 private async loadReceipt(snapshot:Trip){
   try {
     const [current,entries]=await Promise.all([this.api.request<Trip>('/trips/'+snapshot.id),
       this.api.request<typeof this.receiptPayments>('/trips/'+snapshot.id+'/transactions')]);
     if(this.receiptSnapshot!==snapshot)return;
     this.receiptSnapshot=current;this.receiptPayments=entries;
   }catch(e){if(this.receiptSnapshot===snapshot)this.api.error.set(String(e))}
 }
 get receiptTrip():Trip|null {
   const original=this.receiptSnapshot;
   if(!original)return null;
   return [original,...this.api.trips(),...(this.historyResult?.content??[]).map(row=>row.trip)]
     .filter(t=>t.id===original.id).reduce((latest,t)=>t.version>latest.version?t:latest);
 }
 receiptDownloading=false;private quoteRequest=0;
 pickupNow=true;
 editingTime=false;
 pickupAt=this.localDate(new Date());
 private pickupClock=setInterval(()=>{
  if(this.pickupNow&&!this.editingTime)this.pickupAt=this.localDate(new Date());
 },10000);
 useNow(){this.pickupNow=true;this.pickupAt=this.localDate(new Date())}
 schedulePickup(value:string){
  this.pickupAt=value;
  this.pickupNow=value===this.localDate(new Date());
 }
 active=computed(()=>this.api.trips().filter(isActive));unread=computed(()=>this.api.notices().filter(n=>!n.readAt));
 visible=computed(()=>this.api.trips().filter(t=>this.tab()==='history'?!isActive(t):isActive(t)));
 selected=computed<Trip|null>(()=>this.visible().find(t=>t.id===this.selectedId())||this.visible()[0]||null);
 get historyMaxPages(){return Math.max(1,this.historyResult?.totalPages||0)}
 startScheduling(){this.pickupNow=false;this.pickupAt=this.localDate(new Date(Date.now()+3600000));this.selectTab('book')}
 selectTab(tab:string){this.tab.set(tab);if(tab==='history'&&!this.historyResult)void this.loadHistory(0)}
 historySearchChanged(){clearTimeout(this.historyTimer);this.historyTimer=setTimeout(()=>void this.loadHistory(0),250)}
 async loadHistory(page:number){const id=++this.historyRequestId;this.historyPage=Math.max(0,page);this.historyLoading=true;const params=new URLSearchParams({status:this.historyStatus,search:this.historySearch,page:String(this.historyPage),size:String(this.historySize)});if(this.historyFrom)params.set('from',this.historyFrom);if(this.historyTo)params.set('to',this.historyTo);try{const result=await this.api.request<HistoryPage>('/history/passenger?'+params);if(id!==this.historyRequestId)return;this.historyResult=result;this.historySelected=result.content.find(row=>row.trip.id===this.historySelected?.trip.id)||result.content[0]||null}catch(e){this.api.error.set(e instanceof Error?e.message:'Could not load trip history.')}finally{if(id===this.historyRequestId)this.historyLoading=false}}
 constructor(){const route=inject(ActivatedRoute);route.queryParamMap.pipe(takeUntilDestroyed()).subscribe(params=>{const view=params.get('view');if(view&&['book','live','history'].includes(view))this.selectTab(view);else if(!params.has('trip'))this.tab.set('home')});const id=Number(new URLSearchParams(window.location.search).get('trip'));if(id>0){this.tab.set('live');this.selectedId.set(id)}effect(()=>{const locations=this.api.locations();if(locations.length&&!this.pickupQuery)this.pickupQuery=locations.find(l=>l.id===this.booking.pickupId)?.name||'';if(locations.length&&!this.destinationQuery)this.destinationQuery=locations.find(l=>l.id===this.booking.destinationId)?.name||'';if(locations.length)void this.refreshFareQuote()})}
 private placeRequest=0;
 searchPlaces(query:string,kind:string){const request=++this.placeRequest;this.focused=kind;
  // A typed address is not yet a verified location.
  if(kind==='pickup')this.booking.pickupId=0;
  else this.booking.destinationId=0;
  this.quoteRequest++;
  this.quoteLoading=false;
  this.fareQuote.set(null);
  this.suggestions=[];
  clearTimeout(this.searchTimer);if(query.trim().length<2){this.suggestions=[];return}this.searchTimer=setTimeout(async()=>{try{const results=await this.api.request<PlaceSuggestion[]>('/places/search?q='+encodeURIComponent(query));if(request===this.placeRequest)this.suggestions=results}catch{if(request===this.placeRequest)this.suggestions=[]}},300)}
 async choosePlace(place:PlaceSuggestion,kind:string){clearTimeout(this.searchTimer);const request=++this.placeRequest;let location;
  try{location=await this.api.request<any>('/locations/resolve','POST',place)}
  catch(e){if(request===this.placeRequest)this.api.error.set(e instanceof Error?e.message:this.i18n.text('couldNotLoad'));return}
  if(request!==this.placeRequest)return;this.api.locations.update(locations=>locations.some(item=>item.id===location.id)?locations:[...locations,location]);if(kind==='pickup'){this.booking.pickupId=location.id;this.pickupQuery=location.name;if(this.booking.destinationId===location.id){this.booking.destinationId=0;this.destinationQuery=''}}else{this.booking.destinationId=location.id;this.destinationQuery=location.name}this.suggestions=[];this.focused='';void this.refreshFareQuote()}
 pickupChanged(){if(this.booking.destinationId===this.booking.pickupId){this.booking.destinationId=0;this.destinationQuery=''}void this.refreshFareQuote()}
 async refreshFareQuote(){const pickupId=this.booking.pickupId,destinationId=this.booking.destinationId;if(!pickupId||!destinationId||pickupId===destinationId)return;const request=++this.quoteRequest;this.quoteLoading=true;try{const quote=await this.api.request<FareQuote>(`/fares/quote?pickupId=${pickupId}&destinationId=${destinationId}&rideType=${this.booking.rideType}`);if(request===this.quoteRequest)this.fareQuote.set(quote)}catch{if(request===this.quoteRequest)this.fareQuote.set(null)}finally{if(request===this.quoteRequest)this.quoteLoading=false}}
 fareCalculation(trip:Trip){const distance=new Intl.NumberFormat(this.i18n.language()==='fr'?'fr-FR':'en-US',{minimumFractionDigits:1,maximumFractionDigits:2}).format(trip.distanceKm||0);return `${distance} km × USD ${(trip.fareRateCentsPerKm/100).toFixed(2)}/km${trip.fareDiscountPercent?' × '+(100-trip.fareDiscountPercent)+'%':''} = USD ${(trip.fareCents/100).toFixed(2)}`}
 async submitRating(row:HistoryTrip){const ok=await this.api.act(()=>this.api.request(`/trips/${row.trip.id}/rating`,'POST',{score:this.ratingDraft,comment:this.ratingComment}),this.i18n.text('ratingSaved'));if(ok){this.ratingComment='';await this.loadHistory(this.historyPage)}}
 async downloadReceipt(trip:Trip){if(this.receiptDownloading)return;this.receiptDownloading=true;try{await this.api.download(`/trips/${trip.id}/receipt?language=${this.i18n.language()}`,`airport-shuttle-${trip.id}-receipt.pdf`)}catch(e){this.api.error.set(e instanceof Error?e.message:'Could not download the receipt.')}finally{this.receiptDownloading=false}}
 localDate(date:Date){return new Date(date.getTime()-date.getTimezoneOffset()*60000).toISOString().slice(0,16)}
 pickup(){return this.api.locations().find(l=>l.id===this.booking.pickupId)||null}
 destinations(){return this.api.locations().filter(l=>l.id!==this.booking.pickupId)}
 destination(){return this.api.locations().find(l=>l.id===this.booking.destinationId)||null}
 canModify(t:Trip){return (t.rideType||'REGULAR')==='REGULAR'&&isActive(t)}
 setStopPosition(position:string){this.passengerRoute.stopPosition=position;this.passengerRoute.stopLocationId=null}
 stopLocations(t:Trip){return this.api.locations().filter(l=>l.id!==this.passengerRoute.pickupId&&l.id!==this.passengerRoute.destinationId&&(this.passengerRoute.stopPosition!=='AFTER_DESTINATION'||l.id!==t.via?.id))}
 beginPassengerEdit(e:Event,t:Trip){if(!(e.currentTarget as HTMLElement).parentElement?.hasAttribute('open')){const tripLocations=[t.pickup,t.destination,t.via].filter((location):location is NonNullable<typeof location>=>!!location);this.api.locations.update(locations=>{const ids=new Set(locations.map(location=>location.id));return [...locations,...tripLocations.filter(location=>!ids.has(location.id))]});this.passengerRoute={pickupId:t.pickup.id,destinationId:t.destination.id,viaId:t.via?.id||null,stopLocationId:t.via?.id||null,stopPosition:'BEFORE_DESTINATION',notes:t.notes,version:t.version}}}
 routePreview:{key:string;distanceKm:number;usdCents:number;xofAmount:number}|null=null;
 routePayload(){
   const form=this.passengerRoute;
   const append=form.stopPosition==='AFTER_DESTINATION' && form.stopLocationId!==null;
   return {pickupId:form.pickupId,destinationId:append?form.stopLocationId!:form.destinationId,
     viaId:append?form.destinationId:form.stopLocationId,notes:form.notes,version:form.version};
 }
 previewKey(trip:Trip){return JSON.stringify([trip.id,trip.version,this.routePayload()])}
 proposedRoute(){const r=this.routePayload();return [r.pickupId,r.viaId,r.destinationId].filter(id=>id!=null).map(id=>this.api.locations().find(l=>l.id===id)?.name).join(' → ')}
 async savePassengerEdit(t:Trip){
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
   const saved=await this.api.act(async()=>{const updated=await this.api.request<Trip>('/trips/'+t.id+'/route','PUT',confirmed);result.trip=updated;this.passengerRoute={pickupId:updated.pickup.id,destinationId:updated.destination.id,viaId:updated.via?.id||null,stopLocationId:updated.via?.id||null,stopPosition:'BEFORE_DESTINATION',notes:updated.notes,version:updated.version}},'Ride updated and fare recalculated.');if(saved&&result.trip){const latest=result.trip;this.api.trips.update(items=>items.map(item=>item.id===latest.id?latest:item))}}
 @ViewChild('payment') payment!:ElementRef<HTMLDialogElement>;
 get frPay(){return this.i18n.language()==='fr'}
 methods=[{id:'CASH',label:'Cash'},{id:'ORANGE_MONEY',label:'Orange Money'},{id:'MOOV_MONEY',label:'Moov Money'},{id:'WAVE',label:'Wave'}];
 method='CASH';enabledMethods=['CASH'];rideCount=1;total=0;checkoutInfo='';resume='';pendingId='';
 private opening=false;
 private checkoutKey(){return 'checkout-'+this.api.user()?.id}
 ngOnInit(){
  const url=new URL(location.href);
  const checkout=url.searchParams.get('checkout');
  if(checkout){
   for(const name of ['checkout','token','cancelled'])url.searchParams.delete(name);
   history.replaceState(history.state,'',url);
  }
  this.pendingId=(checkout&&/^[a-f0-9-]{36}$/i.test(checkout)?checkout:null)||sessionStorage.getItem(this.checkoutKey())||'';
  if(this.pendingId)void this.verifyPayment();
 }
 private finish(id:number){
  this.pendingBooking=undefined;
  sessionStorage.removeItem('shuttle-pending-booking:'+this.api.user()?.id);
  sessionStorage.removeItem(this.checkoutKey());
  this.pendingId=this.checkoutInfo=this.resume='';
  this.selectedId.set(id);
  this.tab.set('live');
  this.useNow();
  this.returnAt='';
 }
 private handleCheckout(data:{id:string,state:string,url?:string,tripId?:number},redirect=false){
  if(data.state==='PAID'&&data.tripId){this.finish(data.tripId);return}
  this.pendingId=data.id;
  sessionStorage.setItem(this.checkoutKey(),this.pendingId);
  this.resume=data.url||'';
  if(data.state==='FAILED'){
   this.checkoutInfo=this.frPay?'Paiement non effectué. Aucun trajet demandé.':'Payment failed. No ride was requested.';
   this.pendingId='';this.pendingBooking=undefined;
   sessionStorage.removeItem(this.checkoutKey());
   sessionStorage.removeItem('shuttle-pending-booking:'+this.api.user()?.id);
  }else if(data.state==='REVIEW'){
   this.checkoutInfo=(this.frPay?'Contactez la répartition avant de repayer. Référence ':'Contact dispatch before paying again. Reference ')+data.id;
  }else{
   this.checkoutInfo=this.frPay?'En attente de confirmation du paiement.':'Waiting for payment confirmation. No ride has been dispatched yet.';
   if(redirect&&this.resume)location.assign(this.resume);
  }
 }
 async verifyPayment(){
  if(!this.pendingId)return;
  this.checkoutInfo=this.frPay?'Vérification du paiement…':'Checking payment…';
  const ok=await this.api.act(async()=>{
   this.handleCheckout(await this.api.request('/payment/checkouts/'+encodeURIComponent(this.pendingId)+'/verify','POST'));
  },'');
  if(!ok){
   this.checkoutInfo=this.api.error();
   if(this.pendingId!==sessionStorage.getItem(this.checkoutKey()))this.pendingId='';
  }
 }
 async book(){
  if(this.opening||this.api.busy())return;
  if(this.pendingId){await this.verifyPayment();return}
  if(!this.booking.pickupId||!this.booking.destinationId||this.booking.pickupId===this.booking.destinationId){
   this.api.error.set(this.i18n.text('chooseDifferentLocations'));return;
  }
  this.opening=true;this.api.error.set('');
  try{
   const rides=this.makeBookings();
   if(rides.some(b=>b.pickupAt!==null&&Date.parse(b.pickupAt)<Date.now()+60000))throw new Error(this.frPay?'Choisissez une heure de départ future.':'Choose a pickup time at least a minute from now.');
   if(rides.length>30)throw new Error(this.i18n.text('recurrenceLimit'));
   const [available,pref]=await Promise.all([this.api.request<string[]>('/payment/methods'),this.api.request<{provider:string}>('/payment/preference')]);
   this.enabledMethods=['CASH',...available];
   this.method=available.includes(pref.provider)?pref.provider:'CASH';
   await this.refreshFareQuote();
   const quote=this.fareQuote();
   if(!quote)throw new Error(this.i18n.text('couldNotLoad'));
   this.rideCount=rides.length;
   this.total=quote.xofAmount*rides.length;
   if(this.bookingKind==='ROUND_TRIP'){
    const back=await this.api.request<FareQuote>('/fares/quote?pickupId='+rides[1].pickupId+'&destinationId='+rides[1].destinationId+'&rideType='+this.booking.rideType);
    this.total=quote.xofAmount+back.xofAmount;
   }
   this.payment.nativeElement.showModal();
  }catch(e){this.api.error.set(e instanceof Error?e.message:this.i18n.text('couldNotLoad'))}
  finally{this.opening=false}
 }
 async confirmBooking(){
  const account=this.api.user()?.id;
  if(!account||this.api.busy())return;
  if(!this.booking.pickupId||!this.booking.destinationId||this.booking.pickupId===this.booking.destinationId){
   this.api.error.set(this.i18n.text('chooseDifferentLocations'));return;
  }
  await this.api.act(async()=>{
   const bookings=this.makeBookings().map(b=>({...b,paymentMethod:this.method}));
   if(bookings.length>30)throw new Error(this.i18n.text('recurrenceLimit'));
   if(bookings.some(b=>b.pickupAt!==null&&Date.parse(b.pickupAt)>Date.now()+180*86400000))throw new Error(this.i18n.text('bookingWindowLimit'));
   const kind=this.bookingKind, frequency=kind==='RECURRING'?this.frequency:'NONE';
   // Persist only a digest and random keys, never addresses or pickup notes.
   const bytes=new TextEncoder().encode(JSON.stringify({account,kind,frequency,bookings}));
   const fingerprint=Array.from(new Uint8Array(await crypto.subtle.digest('SHA-256',bytes))).join('-');
   if(account!==this.api.user()?.id)return;
   const storageKey='shuttle-pending-booking:'+account;
   let pending=this.pendingBooking;
   try{pending??=JSON.parse(sessionStorage.getItem(storageKey)||'null')}catch{}
   const keys=pending?.fingerprint===fingerprint&&pending.keys?.length===bookings.length
     ?pending.keys:bookings.map(()=>crypto.randomUUID());
   this.pendingBooking={fingerprint,keys};
   try{sessionStorage.setItem(storageKey,JSON.stringify(this.pendingBooking))}catch{}
   const series={kind,frequency,bookings:bookings.map((booking,i)=>({...booking,requestKey:keys[i]}))};
   if(this.method==='CASH'){
    const trips=await this.api.request<Trip[]>('/trips/series','POST',series);
    this.finish(trips[0].id);
   }else{
    this.handleCheckout(await this.api.request('/payment/checkouts','POST',{series,amountXof:this.total}),true);
   }
   this.payment.nativeElement.close();
  },this.method==='CASH'?this.i18n.text('rideRequested'):'');
 }
 ngOnDestroy(){
  clearInterval(this.pickupClock);
  clearTimeout(this.searchTimer);
  clearTimeout(this.historyTimer);
  this.historyRequestId++;
  this.quoteRequest++;
  this.placeRequest++;
 }
 private makeBookings(){const start=this.pickupNow?new Date():new Date(this.pickupAt);start.setSeconds(0,0);const times:Date[]=[start];if(this.bookingKind==='ROUND_TRIP'){if(!this.returnAt||new Date(this.returnAt)<=start)throw new Error(this.i18n.text('returnDateInvalid'));times.push(new Date(this.returnAt))}else if(this.bookingKind==='RECURRING'){if(!this.repeatUntil)throw new Error(this.i18n.text('chooseRepeatEnd'));const end=new Date(this.repeatUntil+'T23:59:59');if(end<start)throw new Error(this.i18n.text('chooseRepeatEnd'));const increment=this.frequency==='DAILY'?1:7;for(let date=new Date(start.getTime()+increment*86400000);date<=end&&times.length<31;date=new Date(date.getTime()+increment*86400000))times.push(date)}return times.map((date,index)=>({...this.booking,flight:this.bookingKind==='ROUND_TRIP'&&index===1?this.returnFlight:this.booking.flight,pickupId:this.bookingKind==='ROUND_TRIP'&&index===1?this.booking.destinationId:this.booking.pickupId,destinationId:this.bookingKind==='ROUND_TRIP'&&index===1?this.booking.pickupId:this.booking.destinationId,pickupAt:this.pickupNow&&index===0?null:date.toISOString(),...(this.pickupNow&&index===0?{pickupNow:true}:{})}))}
 cancellable(t:Trip){return !['BOARDING','IN_TRANSIT','COMPLETED','CANCELLED'].includes(t.status)}
 cancel(t:Trip){this.cancelTarget=t}
 async confirmCancel(){const t=this.cancelTarget;if(!t)return;this.cancelTarget=null;await this.api.act(()=>this.api.request('/trips/'+t.id+'/status','PUT',{status:'CANCELLED',version:t.version}),'Ride cancelled.')}
 fresh(t:Trip){return !!t.locationAt&&Date.now()-Date.parse(t.locationAt)<120000}
 async notifications(){if(this.phone.native){await this.phone.enable();if(this.phone.push)this.api.success.set(this.phone.fr?'Notifications activées':'Ride alerts enabled');else this.api.error.set(this.phone.message);return}this.api.act(()=>this.api.enablePush(),'Arrival alerts enabled for this browser.')}
 read(id:number){this.api.act(()=>this.api.request('/notifications/'+id+'/read','PUT'), '')}
}
