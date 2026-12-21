import { FleetPage } from './fleet-page';
import { DirectoryPages } from './directory-pages';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { DirectorySearch } from './directory-search';
import { StaffDirectory } from './staff';
import { VehicleDocuments } from './vehicle-documents';
interface PendingDocument {insurance:boolean;expires:string;file:File|null;description:string;requestId:string}
import { Component, inject } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { IonIcon } from '@ionic/angular/standalone';
import { Api, User, Vehicle } from './api';
import { I18n, TranslatePipe } from './i18n';

@Component({selector:'fleet-management',standalone:true,imports:[CommonModule,FormsModule,RouterLink,IonIcon,TranslatePipe,VehicleDocuments,StaffDirectory,DirectorySearch,DirectoryPages],styleUrl:'./vehicle-documents.css',template:`
 <section class="fleet-page">
  <div class="page-heading fleet-page-heading"><div><div class="eyebrow">{{'operations'|tr}}</div><h1>{{assignmentPage ? ('assignmentSection'|tr) : ('fleetManagement'|tr)}}</h1><p class="fleet-intro">{{assignmentPage ? ('assignmentHint'|tr) : ('fleetManagementHint'|tr)}}</p></div><a *ngIf="assignmentPage" class="back-link" routerLink="/drivers" [attr.aria-label]="'back'|tr"><ion-icon name="arrow-back-outline" /></a></div>
  <div class="fleet-actions" *ngIf="!assignmentPage"><a class="fleet-action-link" routerLink="/drivers/assign"><ion-icon name="git-compare-outline" />{{'assignmentSection'|tr}}</a></div>

  <ng-container *ngIf="!assignmentPage">
   <details class="fleet-accordion" open>
    <summary><span class="fleet-summary-icon"><ion-icon name="people-outline" /></span><span><strong>{{'driversSection'|tr}}</strong><small>{{'driversSectionHint'|tr}}</small></span><b>{{drivers.result.count}}</b></summary>
    <div class="fleet-accordion-body">
     <form class="fleet-form" ngNativeValidate (ngSubmit)="saveDriver()"><div class="fleet-form-heading"><h2>{{editingDriverId ? ('editDriver'|tr) : ('registerDriver'|tr)}}</h2><button *ngIf="editingDriverId" type="button" class="text-button compact-button" (click)="newDriver()">{{'cancel'|tr}}</button></div>
      <div class="form-row"><label>{{'firstName'|tr}}<input name="driverFirstName" [(ngModel)]="driverForm.firstName" required maxlength="50" autocomplete="given-name"></label><label>{{'lastName'|tr}}<input name="driverLastName" [(ngModel)]="driverForm.lastName" required maxlength="50" autocomplete="family-name"></label></div>
      <div class="form-row"><label>{{'phone'|tr}}<input name="driverPhone" type="tel" [(ngModel)]="driverForm.phone" required maxlength="30" autocomplete="tel"></label><label>{{'email'|tr}}<input name="driverEmail" type="email" [(ngModel)]="driverForm.email" required maxlength="190" autocomplete="email"></label></div>
      <div class="form-row"><label class="full-address-field">{{'fullAddress'|tr}}<textarea name="driverAddress" [(ngModel)]="driverForm.address" required maxlength="500" rows="3" autocomplete="street-address"></textarea></label></div><div class="form-row"><label *ngIf="!editingDriverId">{{'temporaryPassword'|tr}}<input name="driverPassword" type="password" [(ngModel)]="driverForm.password" required minlength="10" maxlength="72" autocomplete="new-password"></label><div class="license-stack"><label class="license-upload-field">{{'driverLicense'|tr}}<input name="driverLicense" type="file" accept="application/pdf,image/jpeg,image/png,.pdf,.jpg,.jpeg,.png" (change)="licenseSelected($event)"><small class="muted" *ngIf="selectedLicense">{{selectedLicense.name}}</small><small class="muted" *ngIf="!selectedLicense && editingDriverId && editingDriverHasLicense">{{'licenseAlreadyUploaded'|tr}}</small></label>
       <label>{{fr?'Expiration du permis':'License expiration date'}}
         <input type="date" name="licenseExpires" [(ngModel)]="licenseExpires" [required]="!!selectedLicense||!!originalExpiry" [disabled]="!selectedLicense&&!editingDriverHasLicense">
       </label>
       <small class="expired" *ngIf="expired(licenseExpires)">{{fr?'Permis expiré · Renouvellement requis':'License expired · Renewal required'}}</small>
      </div></div>
      <div class="fleet-form-actions"><button class="primary-action" type="submit" [disabled]="api.busy()">{{api.busy() ? ('saving'|tr) : (editingDriverId ? ('saveDriver'|tr) : ('registerDriver'|tr))}}</button><button *ngIf="editingDriverId" type="button" class="secondary-action" (click)="newDriver()">{{'cancel'|tr}}</button></div>
     </form>
     <div class="fleet-record-list"><div class="fleet-list-heading"><h3>{{'registeredDrivers'|tr}}</h3><span>{{drivers.result.total}}</span></div>
       <directory-search [label]="fr?'Rechercher un chauffeur':'Search drivers'" [hint]="fr?'Nom, téléphone ou e-mail':'Name, phone or email'"
         [applied]="drivers.query" (searched)="drivers.search($event)"></directory-search>
       <div class="fleet-record" *ngFor="let driver of drivers.result.rows"><span class="fleet-record-icon"><ion-icon name="person-outline" /></span><span class="fleet-record-main"><button type="button" class="profile-record-name" (click)="openDriverProfile(driver)">{{driver.name}}</button><small *ngIf="!driver.licenseExpires">{{driver.hasLicenseDocument?(fr?'Expiration du permis à renseigner':'License expiration missing'):(fr?'Permis à ajouter':'License not uploaded')}}</small><small *ngIf="driver.licenseExpires" [class.expired]="expired(driver.licenseExpires)">{{expired(driver.licenseExpires)?(fr?'Permis expiré · Bloqué':'License expired · Blocked'):(fr?'Expiration du permis':'License expires')}} · {{driver.licenseExpires}}</small><small>{{driver.phone || ('phone'|tr)}} · {{driver.email}}</small><small>{{driver.vehicleLabel || ('noAssignedVehicle'|tr)}}</small><small *ngIf="driver.ratingCount">★ {{driver.averageRating|number:'1.1-1'}} / 5 · {{driver.ratingCount}}</small><small class="driver-status" [class.blocked-status]="!driver.active">{{driver.active ? ('driverActive'|tr) : ('driverBlocked'|tr)}}</small></span><button class="text-button compact-button block-action" type="button" (click)="askDriverStatus(driver)">{{driver.active ? ('blockDriver'|tr) : ('unblockDriver'|tr)}}</button><button *ngIf="driver.active" class="icon-button" type="button" [attr.aria-label]="'editDriver'|tr" (click)="editDriver(driver)"><ion-icon name="create-outline" /></button><button *ngIf="driver.active" class="icon-button danger-icon" type="button" [attr.aria-label]="'removeDriver'|tr" (click)="askDelete('driver',driver.id,driver.name)"><ion-icon name="trash-outline" /></button></div><p class="empty compact" *ngIf="!drivers.loading && !drivers.error && !drivers.result.count">{{'noDrivers'|tr}}</p><p class="empty compact" *ngIf="drivers.result.count && !drivers.result.rows.length">{{fr?'Aucun chauffeur trouvé.':'No matching drivers.'}}</p>
       <p role="alert" *ngIf="drivers.error">{{drivers.error}}</p>
       <directory-pages [total]="drivers.result.total" [page]="drivers.result.page" [size]="drivers.size" [loading]="drivers.loading"
         (go)="drivers.load($event)" (resize)="drivers.resize($event)"></directory-pages>
     </div>
    </div>
   </details>

   <details class="fleet-accordion">
    <summary><span class="fleet-summary-icon"><ion-icon name="car-outline" /></span><span><strong>{{'vehiclesSection'|tr}}</strong><small>{{'vehiclesSectionHint'|tr}}</small></span><b>{{vehicles.result.count}}</b></summary>
    <div class="fleet-accordion-body">
     <form class="fleet-form" ngNativeValidate (ngSubmit)="saveVehicle()"><div class="fleet-form-heading"><h2>{{editingVehicleId ? ('editVehicle'|tr) : ('addVehicle'|tr)}}</h2><div class="fleet-form-heading-actions"><small class="muted" *ngIf="referenceBusy">{{'loadingVehicleOptions'|tr}}</small><button *ngIf="editingVehicleId" type="button" class="text-button compact-button" [disabled]="api.busy()" (click)="newVehicle()">{{'cancel'|tr}}</button></div></div><div class="form-row"><label>{{'vehicleYear'|tr}}<select name="vehicleYear" [(ngModel)]="vehicleForm.year" (ngModelChange)="onVehicleYearChange($event)" required><option [ngValue]="null">{{'chooseYear'|tr}}</option><option *ngFor="let year of catalogYears" [ngValue]="year">{{year}}</option></select></label><label>{{'vehicleMake'|tr}}<select name="vehicleMake" [(ngModel)]="vehicleForm.make" (ngModelChange)="onVehicleMakeChange($event)" [disabled]="!vehicleForm.year" required><option value="">{{'chooseMake'|tr}}</option><option *ngFor="let make of catalogMakes" [value]="make">{{make}}</option></select></label><label>{{'vehicleModel'|tr}}<select name="vehicleModel" [(ngModel)]="vehicleForm.model" (ngModelChange)="onVehicleModelChange($event)" [disabled]="!vehicleForm.make" required><option value="">{{'chooseModel'|tr}}</option><option *ngFor="let model of catalogModels" [value]="model">{{model}}</option></select></label></div><div class="form-row"><label>{{'engineType'|tr}}<select name="engineType" [(ngModel)]="vehicleForm.engineType" [disabled]="!vehicleForm.model"><option value="">{{'chooseEngineType'|tr}}</option><option *ngFor="let engine of catalogEngineTypes" [value]="engine">{{engine}}</option></select></label><label>{{'licensePlate'|tr}}<input name="licensePlate" [(ngModel)]="vehicleForm.licensePlate" maxlength="40" autocomplete="off"></label><label>{{'vin'|tr}}<input name="vin" [(ngModel)]="vehicleForm.vin" maxlength="40" autocomplete="off"></label></div><div class="form-row"><label>{{'mileage'|tr}}<input name="mileage" type="number" min="0" max="2000000" [(ngModel)]="vehicleForm.mileage"></label><label>{{'vehicleColor'|tr}}<select name="vehicleColor" [(ngModel)]="vehicleForm.color" required><option *ngFor="let color of vehicleColors" [value]="color">{{color}}</option></select></label><label>{{'vehicleDoors'|tr}}<select name="vehicleDoors" [(ngModel)]="vehicleForm.doors" required><option *ngFor="let doors of vehicleDoors" [value]="doors">{{doors}}</option></select></label></div><div class="form-row"><label>{{'vehicleSeatbelts'|tr}}<select name="vehicleSeatbelts" [(ngModel)]="vehicleForm.seatbelts" required><option *ngFor="let belts of vehicleSeatbeltOptions" [ngValue]="belts">{{belts}} {{'seatbelts'|tr}}</option></select></label><label class="checkbox-label"><input type="checkbox" name="wheelchairRamp" [(ngModel)]="vehicleForm.wheelchairRamp">{{'wheelchairRamp'|tr}}</label></div>
     <vehicle-documents *ngIf="editingVehicleId as id" [vehicleId]="id" [revision]="documentRevision"></vehicle-documents>
     <div class="document-editor">
       <button type="button" class="add-vehicle-document" (click)="addDocument(true)" [disabled]="api.busy()||addingInsurance">
         + {{fr?'Ajouter ou renouveler l’assurance':'Add or renew insurance'}}
       </button>
       <div class="document-row" [class.policy]="doc.insurance" *ngFor="let doc of pendingDocuments; index as i">
         <label>{{doc.insurance?(fr?'Assurance du véhicule':'Vehicle insurance'):'Document '+(i+1)}}
           <input type="file" required accept="application/pdf,image/jpeg,image/png" [disabled]="api.busy()" (change)="chooseDocument(doc,$event)">
         </label>
         <label *ngIf="doc.insurance">{{fr?'Expiration de l’assurance':'Insurance expiration date'}}
           <input type="date" required [ngModelOptions]="{standalone:true}" [(ngModel)]="doc.expires" (ngModelChange)="doc.requestId=''" [disabled]="api.busy()">
         </label>
         <label *ngIf="!doc.insurance">Description
           <input required maxlength="300" [ngModelOptions]="{standalone:true}" [(ngModel)]="doc.description" [disabled]="api.busy()" (ngModelChange)="doc.requestId=''" [placeholder]="fr?'Carte grise…':'Registration…'">
         </label>
         <button type="button" class="text-button danger-text" [disabled]="api.busy()" (click)="pendingDocuments.splice(i,1)">{{fr?'Retirer':'Remove'}}</button>
       </div>
       <small class="muted" *ngIf="addingInsurance">{{fr?'Cette police remplacera la précédente pour les attributions.':'This policy replaces the previous one for dispatch checks.'}}</small>
       <small class="muted" *ngIf="pendingDocuments.length">PDF, JPEG, PNG · {{fr?'10 Mo par fichier maximum':'Up to 10 MB per file'}}</small>
       <button class="add-vehicle-document" type="button" [disabled]="api.busy()" (click)="addDocument()">
         <svg aria-hidden="true" viewBox="0 0 24 24" width="21" height="21" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
           <path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8zM14 2v6h6M9 14h6m-3-3v6"/>
         </svg>
         {{fr?'Ajouter un document du véhicule':'Add vehicle document'}}
       </button>
     </div>
     <div class="fleet-form-actions"><button class="primary-action" type="submit" [disabled]="api.busy()">{{api.busy() ? ('saving'|tr) : (editingVehicleId ? ('saveVehicle'|tr) : ('addVehicle'|tr))}}</button><button *ngIf="editingVehicleId" type="button" class="secondary-action" [disabled]="api.busy()" (click)="newVehicle()">{{'cancel'|tr}}</button></div></form>
     <div class="fleet-record-list"><div class="fleet-list-heading"><h3>{{'vehicleInventory'|tr}}</h3><span>{{vehicles.result.total}}</span></div>
       <directory-search [label]="fr?'Rechercher un véhicule':'Search vehicles'" [hint]="fr?'Marque, modèle ou plaque':'Make, model or plate'"
         [applied]="vehicles.query" (searched)="vehicles.search($event)"></directory-search>
       <div class="fleet-record" *ngFor="let vehicle of vehicles.result.rows"><span class="fleet-record-icon"><ion-icon name="car-outline" /></span><span class="fleet-record-main"><button type="button" class="profile-record-name" (click)="openVehicleProfile(vehicle)">{{formatVehicle(vehicle)}}</button><small *ngIf="!vehicle.insuranceExpires">{{fr?'Assurance à vérifier · Échéance inconnue':'Check insurance · No expiration on file'}}</small><small *ngIf="vehicle.insuranceExpires" [class.expired]="expired(vehicle.insuranceExpires)">{{expired(vehicle.insuranceExpires)?(fr?'Assurance expirée · Bloqué':'Insurance expired · Blocked'):(fr?'Expiration de l’assurance':'Insurance expires')}} · {{vehicle.insuranceExpires}}</small><small>{{vehicle.licensePlate || ('licensePlate'|tr)}} · {{vehicle.engineType || ('engineType'|tr)}}</small><small>{{vehicleDetails(vehicle)}} · {{'assignedDriver'|tr}}: {{vehicle.driverName || ('unassigned'|tr)}}</small></span><button *ngIf="vehicle.driverId" class="text-button compact-button danger-text" type="button" (click)="unassign(vehicle)">{{'unassign'|tr}}</button><button class="icon-button" type="button" [attr.aria-label]="'editVehicle'|tr" (click)="editVehicle(vehicle)"><ion-icon name="create-outline" /></button><button class="icon-button danger-icon" type="button" [attr.aria-label]="'removeVehicle'|tr" (click)="askDelete('vehicle',vehicle.id,formatVehicle(vehicle))"><ion-icon name="trash-outline" /></button></div><p class="empty compact" *ngIf="!vehicles.loading && !vehicles.error && !vehicles.result.count">{{'noVehicles'|tr}}</p><p class="empty compact" *ngIf="vehicles.result.count && !vehicles.result.rows.length">{{fr?'Aucun véhicule trouvé.':'No matching vehicles.'}}</p>
       <p role="alert" *ngIf="vehicles.error">{{vehicles.error}}</p>
       <directory-pages [total]="vehicles.result.total" [page]="vehicles.result.page" [size]="vehicles.size" [loading]="vehicles.loading"
         (go)="vehicles.load($event)" (resize)="vehicles.resize($event)"></directory-pages>
     </div>
    </div>
   </details>
   <staff-directory></staff-directory>
  </ng-container>

  <section class="assignment-panel" *ngIf="assignmentPage"><div class="assignment-panel-heading"><div><h2>{{'assignDriverTitle'|tr}}</h2><p>{{'assignDriverHint'|tr}}</p></div></div>
    <form class="assignment-form fleet-form" ngNativeValidate (ngSubmit)="assignDriver()">
      <div>
        <label>{{'selectDriver'|tr}}
          <select name="assignmentDriver" [(ngModel)]="assignmentDriverId" required>
            <option [ngValue]="null">{{'selectDriver'|tr}}</option>
            <option *ngFor="let driver of activeDrivers.result.rows" [ngValue]="driver.id">{{driver.name}}{{driver.vehicleLabel ? ' · '+driver.vehicleLabel : ''}}</option>
          </select>
        </label>
        <directory-pages *ngIf="activeDrivers.result.total>activeDrivers.size" [total]="activeDrivers.result.total" [page]="activeDrivers.result.page"
          [size]="activeDrivers.size" [loading]="activeDrivers.loading" (go)="assignmentDriverId=null;activeDrivers.load($event)"
          (resize)="assignmentDriverId=null;activeDrivers.resize($event)"></directory-pages>
        <p role="alert" *ngIf="activeDrivers.error">{{activeDrivers.error}}</p>
      </div>
      <div>
        <label>{{'selectVehicle'|tr}}
          <select name="assignmentVehicle" [(ngModel)]="assignmentVehicleId" required>
            <option [ngValue]="null">{{'selectVehicle'|tr}}</option>
            <option *ngFor="let vehicle of vehicles.result.rows" [ngValue]="vehicle.id" [disabled]="expired(vehicle.insuranceExpires)">{{formatVehicle(vehicle)}}{{expired(vehicle.insuranceExpires)?(fr?' · Assurance expirée':' · Insurance expired'):''}}{{vehicle.driverName ? ' · '+vehicle.driverName : ''}}</option>
          </select>
        </label>
        <directory-pages *ngIf="vehicles.result.total>vehicles.size" [total]="vehicles.result.total" [page]="vehicles.result.page"
          [size]="vehicles.size" [loading]="vehicles.loading" (go)="assignmentVehicleId=null;vehicles.load($event)"
          (resize)="assignmentVehicleId=null;vehicles.resize($event)"></directory-pages>
        <p role="alert" *ngIf="vehicles.error">{{vehicles.error}}</p>
      </div>
      <div class="fleet-form-actions">
        <button class="primary-action" type="submit" [disabled]="api.busy() || !assignmentDriverId || !assignmentVehicleId">{{api.busy() ? ('saving'|tr) : ('assign'|tr)}}</button>
      </div>
    </form>
    <div class="assignment-list">
      <div class="fleet-list-heading"><h3>{{'currentAssignments'|tr}}</h3><span>{{assignments.result.total}}</span></div>
      <directory-search [label]="fr?'Rechercher une affectation':'Search current assignments'"
        [hint]="fr?'Chauffeur, téléphone ou plaque':'Driver, phone or plate'"
        [applied]="assignments.query" (searched)="assignments.search($event)"></directory-search>
      <div class="assignment-row" *ngFor="let vehicle of assignments.result.rows">
        <span><strong>{{vehicle.driverName}}</strong><small>{{formatVehicle(vehicle)}}{{vehicle.driverPhone ? ' · '+vehicle.driverPhone : ''}}</small><small class="expired" *ngIf="expired(vehicle.insuranceExpires)">{{fr?'Assurance expirée · Changez de véhicule':'Insurance expired · Assign another vehicle'}}</small></span>
        <button class="text-button compact-button danger-text" type="button" [disabled]="api.busy()" (click)="unassign(vehicle)">{{'unassign'|tr}}</button>
      </div>
      <p role="alert" *ngIf="assignments.error">{{assignments.error}}</p>
      <p class="empty compact" *ngIf="!assignments.loading && !assignments.error && !assignments.result.total">
        {{assignments.query ? (fr?'Aucune affectation trouvée.':'No matching assignments.') : ('noAssignments'|tr)}}
      </p>
      <directory-pages [total]="assignments.result.total" [page]="assignments.result.page"
        [size]="assignments.size" [loading]="assignments.loading" (go)="assignments.load($event)"
        (resize)="assignments.resize($event)"></directory-pages>
    </div>
  </section>
  <div class="profile-modal-backdrop" *ngIf="profileDriver as driver" (click)="closeProfile()"><section class="profile-modal" role="dialog" aria-modal="true" aria-labelledby="driver-profile-title" (click)="$event.stopPropagation()"><header class="profile-modal-header"><div><span class="eyebrow">{{'driver'|tr}}</span><h2 id="driver-profile-title">{{driver.name}}</h2></div><button class="icon-button" type="button" [attr.aria-label]="'closeManagement'|tr" (click)="closeProfile()"><ion-icon name="close-outline"/></button></header><div class="profile-modal-actions"><button class="secondary-action" type="button" (click)="downloadProfile('driver',driver.id,driver.name)"><ion-icon name="download-outline"/>{{'downloadPdf'|tr}}</button><button class="secondary-action" type="button" (click)="printProfile('driver',driver)"><ion-icon name="print-outline"/>{{'print'|tr}}</button></div><article class="profile-paper"><div class="profile-paper-brand"><span class="brand-symbol"><ion-icon name="airplane-outline"/></span><div><strong>Airport Shuttle</strong><small>{{'driverProfile'|tr}}</small></div></div><div class="profile-data-row"><span>{{'fullName'|tr}}</span><strong>{{driver.name}}</strong></div><div class="profile-data-row"><span>{{'phone'|tr}}</span><strong>{{driver.phone || '—'}}</strong></div><div class="profile-data-row"><span>{{'email'|tr}}</span><strong>{{driver.email}}</strong></div><div class="profile-data-row"><span>{{'fullAddress'|tr}}</span><strong>{{driver.address || '—'}}</strong></div><div class="profile-data-row"><span>{{'vehicleName'|tr}}</span><strong>{{driver.vehicleLabel || ('noAssignedVehicle'|tr)}}</strong></div><section class="profile-document"><div><strong>{{'driverLicense'|tr}}</strong><small>{{driver.licenseFileName || ('noLicenseUploaded'|tr)}}</small><small *ngIf="driver.licenseExpires" [class.expired]="expired(driver.licenseExpires)">{{fr?'Expiration':'Expires'}} · {{driver.licenseExpires}}</small></div><div class="profile-modal-actions" *ngIf="driver.hasLicenseDocument"><button class="text-button compact-button" type="button" (click)="downloadLicense(driver)"><ion-icon name="download-outline"/>{{'downloadDocument'|tr}}</button><button class="text-button compact-button" type="button" (click)="printLicense(driver)"><ion-icon name="print-outline"/>{{'printDocument'|tr}}</button></div></section></article></section></div>
  <div class="profile-modal-backdrop" *ngIf="profileVehicle as vehicle" (click)="closeProfile()"><section class="profile-modal" role="dialog" aria-modal="true" aria-labelledby="vehicle-profile-title" (click)="$event.stopPropagation()"><header class="profile-modal-header"><div><span class="eyebrow">{{'vehicleName'|tr}}</span><h2 id="vehicle-profile-title">{{formatVehicle(vehicle)}}</h2></div><button class="icon-button" type="button" [attr.aria-label]="'closeManagement'|tr" (click)="closeProfile()"><ion-icon name="close-outline"/></button></header><div class="profile-modal-actions"><button class="secondary-action" type="button" (click)="downloadProfile('vehicle',vehicle.id,formatVehicle(vehicle))"><ion-icon name="download-outline"/>{{'downloadPdf'|tr}}</button><button class="secondary-action" type="button" (click)="printProfile('vehicle',vehicle)"><ion-icon name="print-outline"/>{{'print'|tr}}</button></div><article class="profile-paper"><div class="profile-paper-brand"><span class="brand-symbol"><ion-icon name="car-outline"/></span><div><strong>Airport Shuttle</strong><small>{{'vehicleProfile'|tr}}</small></div></div><div class="profile-data-row"><span>{{'vehicleYear'|tr}}</span><strong>{{vehicle.year}}</strong></div><div class="profile-data-row"><span>{{'vehicleMake'|tr}}</span><strong>{{vehicle.make}}</strong></div><div class="profile-data-row"><span>{{'vehicleModel'|tr}}</span><strong>{{vehicle.model}}</strong></div><div class="profile-data-row"><span>{{'engineType'|tr}}</span><strong>{{vehicle.engineType || '—'}}</strong></div><div class="profile-data-row"><span>{{'vehicleColor'|tr}}</span><strong>{{vehicle.color}}</strong></div><div class="profile-data-row"><span>{{'vehicleDoors'|tr}}</span><strong>{{vehicle.doors}}</strong></div><div class="profile-data-row"><span>{{'vehicleSeatbelts'|tr}}</span><strong>{{vehicle.seatbelts}}</strong></div><div class="profile-data-row"><span>{{'wheelchairRamp'|tr}}</span><strong>{{vehicle.wheelchairRamp ? ('yes'|tr) : ('no'|tr)}}</strong></div><div class="profile-data-row"><span>{{'licensePlate'|tr}}</span><strong>{{vehicle.licensePlate || '—'}}</strong></div><div class="profile-data-row"><span>VIN</span><strong>{{vehicle.vin || '—'}}</strong></div><div class="profile-data-row"><span>{{'mileage'|tr}}</span><strong>{{vehicle.mileage ?? '—'}}</strong></div><div class="profile-data-row"><span>{{'assignedDriver'|tr}}</span><strong>{{vehicle.driverName || ('unassigned'|tr)}}</strong></div><div class="profile-data-row"><span>{{'phone'|tr}}</span><strong>{{vehicle.driverPhone || '—'}}</strong></div><vehicle-documents [vehicleId]="vehicle.id"></vehicle-documents></article></section></div>
  <div class="confirm-backdrop" *ngIf="driverStatusTarget" (click)="driverStatusTarget=null"><section class="confirm-dialog" role="dialog" aria-modal="true" (click)="$event.stopPropagation()"><div class="confirm-dialog-icon"><ion-icon name="warning-outline" /></div><h2>{{driverStatusTarget.active ? ('blockDriver'|tr) : ('unblockDriver'|tr)}}</h2><p>{{driverStatusTarget.active ? ('blockDriverConfirm'|tr) : ('unblockDriverConfirm'|tr)}} <strong>{{driverStatusTarget.name}}</strong></p><div class="confirm-dialog-actions"><button type="button" class="text-button compact-button" (click)="driverStatusTarget=null">{{'no'|tr}}</button><button type="button" class="primary-action" (click)="confirmDriverStatus()" [disabled]="api.busy()">{{'yes'|tr}}</button></div></section></div>
  <div class="confirm-backdrop" *ngIf="deleteTarget" (click)="deleteTarget=null"><section class="confirm-dialog" role="dialog" aria-modal="true" (click)="$event.stopPropagation()"><div class="confirm-dialog-icon"><ion-icon name="warning-outline" /></div><h2>{{'confirmRemoval'|tr}}</h2><p>{{'confirmRemovalText'|tr}} <strong>{{deleteTarget?.label}}</strong></p><div class="confirm-dialog-actions"><button type="button" class="text-button compact-button" (click)="deleteTarget=null">{{'no'|tr}}</button><button type="button" class="danger-action" (click)="confirmDelete()" [disabled]="api.busy()">{{'yes'|tr}}</button></div></section></div>
 </section>`})
 export class FleetManagement {
 api=inject(Api);i18n=inject(I18n);route=inject(ActivatedRoute);assignmentPage=false;editingDriverId:number|null=null;editingVehicleId:number|null=null;assignmentDriverId:number|null=null;assignmentVehicleId:number|null=null;deleteTarget:{kind:'driver'|'vehicle';id:number;label:string}|null=null;driverStatusTarget:{id:number;name:string;active:boolean}|null=null;profileDriver:User|null=null;profileVehicle:Vehicle|null=null;selectedLicense:File|null=null;
 driverForm={firstName:'',lastName:'',email:'',phone:'',address:'',password:''};vehicleForm={year:null as number|null,make:'',model:'',engineType:'',licensePlate:'',vin:'',mileage:null as number|null,color:'White',doors:'4 doors',seatbelts:4,wheelchairRamp:false};
 catalogYears:number[]=[];catalogMakes:string[]=[];catalogModels:string[]=[];catalogEngineTypes:string[]=[];referenceBusy=false;vehicleColors=['White','Black','Silver','Gray','Blue','Red','Green','Yellow'];vehicleDoors=['2 doors','3 doors','4 doors','5 doors'];vehicleSeatbeltOptions=[2,4,5,6,7,8,9,10,12];
 drivers=new FleetPage<User>(this.api,'drivers');
 vehicles=new FleetPage<Vehicle>(this.api,'vehicles');
 assignments=new FleetPage<Vehicle>(this.api,'assignments');
 activeDrivers=new FleetPage<Pick<User,'id'|'name'|'vehicleLabel'>>(this.api,'active-drivers',20);

 constructor(){
   this.assignmentPage=this.route.snapshot.url.some(segment=>segment.path==='assign');
   if(this.assignmentPage)this.vehicles.size=20;
   else this.loadVehicleReference();
   this.refreshPages();
   this.api.directoryRefresh.pipe(takeUntilDestroyed()).subscribe(()=>this.refreshPages());
 }

 private refreshPages(){
   if(this.assignmentPage){
     if(!this.assignments.loading)void this.assignments.load();
     if(!this.activeDrivers.loading)void this.activeDrivers.load();
   }else if(!this.drivers.loading)void this.drivers.load();
   if(!this.vehicles.loading)void this.vehicles.load();
 }
 formatVehicle(vehicle:Vehicle){return `${vehicle.year} ${vehicle.make} ${vehicle.model}${vehicle.licensePlate?' · '+vehicle.licensePlate:''}`}
 vehicleDetails(vehicle:Vehicle){return `${vehicle.doors} · ${vehicle.seatbelts} ${this.i18n.text('seatbelts')}${vehicle.wheelchairRamp?' · '+this.i18n.text('wheelchairRampShort'):''}`}
 initials(name:string){return name.split(' ').map(part=>part[0]).join('').slice(0,2).toUpperCase()}
 newDriver(){this.licenseExpires=this.originalExpiry='';this.editingDriverHasLicense=false;this.editingDriverId=null;this.selectedLicense=null;this.driverForm={firstName:'',lastName:'',email:'',phone:'',address:'',password:''}}
 licenseExpires='';
 originalExpiry='';
 expired(day?:string){return !!day&&day<new Date().toISOString().slice(0,10)}
 editingDriverHasLicense=false;
 editDriver(driver:User){this.licenseExpires=this.originalExpiry=driver.licenseExpires||'';this.editingDriverHasLicense=!!driver.hasLicenseDocument;const parts=driver.name.trim().split(/\s+/);const firstName=parts.shift()||'';this.editingDriverId=driver.id;this.driverForm={firstName,lastName:parts.join(' '),email:driver.email,phone:driver.phone||'',address:driver.address||'',password:''};this.selectedLicense=null}
 async saveDriver(){const body={name:`${this.driverForm.firstName.trim()} ${this.driverForm.lastName.trim()}`.trim(),email:this.driverForm.email.trim(),phone:this.driverForm.phone.trim(),address:this.driverForm.address.trim(),vehicle:''};const saved:{user?:User}={};const wasEditing=!!this.editingDriverId;const ok=await this.api.act(async()=>{saved.user=wasEditing?await this.api.request<User>(`/drivers/${this.editingDriverId}`,'PUT',body):await this.api.request<User>('/drivers','POST',{...body,password:this.driverForm.password});if(!wasEditing){this.editingDriverId=saved.user.id;this.driverForm.password=''}if(this.selectedLicense){try{await this.api.upload(`/drivers/${saved.user.id}/license`,this.selectedLicense,{expires:this.licenseExpires})}catch(e){throw new Error(`${this.i18n.text('driverSavedLicenseFailed')}: ${e instanceof Error?e.message:''}`)}}else if(this.editingDriverHasLicense&&this.licenseExpires!==this.originalExpiry){
   await this.api.request('/fleet-care/documents/LICENSE/'+saved.user.id,'PUT',{expires:this.licenseExpires});
  }
  void this.api.refreshCare();
 },wasEditing?this.i18n.text('driverUpdated'):this.i18n.text('driverRegistered'));if(ok){this.newDriver();this.selectedLicense=null}else if(saved.user){await this.api.refresh();this.editingDriverId=saved.user.id}}

 licenseSelected(event:Event){const input=event.target as HTMLInputElement;const file=input.files?.[0]||null;if(file&&(file.size>10*1024*1024||!['application/pdf','image/jpeg','image/png'].includes(file.type))){this.api.error.set(this.i18n.text('licenseFileInvalid'));input.value='';this.selectedLicense=null;return}this.selectedLicense=file;this.licenseExpires=file?'':this.originalExpiry}
 openDriverProfile(driver:User){this.profileVehicle=null;this.profileDriver=driver}
 openVehicleProfile(vehicle:Vehicle){this.profileDriver=null;this.profileVehicle=vehicle}
 closeProfile(){this.profileDriver=null;this.profileVehicle=null}
 async downloadProfile(kind:'driver'|'vehicle',id:number,name:string){try{const base=name.toLowerCase().replace(/[^a-z0-9]+/g,'-').replace(/^-|-$/g,'')||kind;await this.api.downloadFile(`/${kind==='driver'?'drivers':'vehicles'}/${id}/profile.pdf`,`${base}-profile.pdf`)}catch(e){this.api.error.set(e instanceof Error?e.message:'Could not download profile PDF.')}}
 async downloadLicense(driver:User){try{const name=(driver.licenseFileName||`driver-${driver.id}-license`).replace(/[^a-zA-Z0-9._-]/g,'_');await this.api.downloadFile(`/drivers/${driver.id}/license`,name)}catch(e){this.api.error.set(e instanceof Error?e.message:'Could not download driver license.')}}
 async printLicense(driver:User){const tab=window.open('about:blank','_blank');if(!tab){this.api.error.set(this.i18n.text('allowPopupsToPrint'));return}try{const blob=await this.api.file(`/drivers/${driver.id}/license/preview`);const url=URL.createObjectURL(blob);if(blob.type.startsWith('image/')){tab.document.write(`<html><head><title>${this.escapeHtml(driver.name)} - ${this.i18n.text('driverLicense')}</title><style>body{margin:0;display:grid;place-items:center;min-height:100vh}img{max-width:100%;max-height:100vh;object-fit:contain}@media print{img{max-height:98vh}}</style></head><body><img src="${url}" onload="setTimeout(()=>window.print(),300)"></body></html>`);tab.document.close()}else{tab.location.href=url;setTimeout(()=>tab.print(),1200)}setTimeout(()=>URL.revokeObjectURL(url),120000)}catch(e){tab.close();this.api.error.set(e instanceof Error?e.message:'Could not open driver license for printing.')}}
 async printProfile(kind:'driver'|'vehicle',entity:User|Vehicle){const tab=window.open('about:blank','_blank');if(!tab){this.api.error.set(this.i18n.text('allowPopupsToPrint'));return}const data=kind==='driver'?[[this.i18n.text('fullName'),(entity as User).name],[this.i18n.text('phone'),(entity as User).phone||'—'],[this.i18n.text('email'),(entity as User).email],[this.i18n.text('fullAddress'),(entity as User).address||'—'],[this.i18n.text('vehicleName'),(entity as User).vehicleLabel||this.i18n.text('noAssignedVehicle')]]:[[this.i18n.text('vehicleYear'),String((entity as Vehicle).year)],[this.i18n.text('vehicleMake'),(entity as Vehicle).make],[this.i18n.text('vehicleModel'),(entity as Vehicle).model],[this.i18n.text('engineType'),(entity as Vehicle).engineType||'—'],[this.i18n.text('vehicleColor'),(entity as Vehicle).color],[this.i18n.text('vehicleDoors'),(entity as Vehicle).doors],[this.i18n.text('vehicleSeatbelts'),String((entity as Vehicle).seatbelts)],[this.i18n.text('wheelchairRamp'),(entity as Vehicle).wheelchairRamp?this.i18n.text('yes'):this.i18n.text('no')],[this.i18n.text('licensePlate'),(entity as Vehicle).licensePlate||'—'],['VIN',(entity as Vehicle).vin||'—'],[this.i18n.text('mileage'),String((entity as Vehicle).mileage??'—')],[this.i18n.text('assignedDriver'),(entity as Vehicle).driverName||this.i18n.text('unassigned')],[this.i18n.text('phone'),(entity as Vehicle).driverPhone||'—']];const title=kind==='driver'?this.i18n.text('driverProfile'):this.i18n.text('vehicleProfile');tab.document.write(`<html><head><title>${this.escapeHtml(title)}</title><style>body{font:15px Arial,sans-serif;color:#20312d;margin:42px}.brand{font-size:12px;color:#087c66;letter-spacing:2px;margin-bottom:30px}.title{font-size:25px;margin-bottom:24px}.row{padding:14px 0;border-bottom:1px solid #d8e2df;display:flex;justify-content:space-between;gap:24px}.row span{color:#66736f}.row strong{text-align:right;white-space:pre-wrap;max-width:65%}@media print{body{margin:18mm}}</style></head><body><div class="brand">AIRPORT SHUTTLE</div><h1 class="title">${this.escapeHtml(title)}</h1>${data.map(([label,value])=>`<div class="row"><span>${this.escapeHtml(label)}</span><strong>${this.escapeHtml(value)}</strong></div>`).join('')}<script>window.onload=()=>setTimeout(()=>window.print(),250)<\/script></body></html>`);tab.document.close()}
 escapeHtml(value:string){return value.replace(/[&<>"']/g,char=>({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[char]!))}

 newVehicle(){this.pendingDocuments=[];this.editingVehicleId=null;this.vehicleForm={year:null,make:'',model:'',engineType:'',licensePlate:'',vin:'',mileage:null,color:'White',doors:'4 doors',seatbelts:4,wheelchairRamp:false}}
 editVehicle(vehicle:Vehicle){if(this.api.busy())return;this.pendingDocuments=[];this.editingVehicleId=vehicle.id;this.vehicleForm={year:vehicle.year,make:vehicle.make,model:vehicle.model,engineType:vehicle.engineType||'',licensePlate:vehicle.licensePlate||'',vin:vehicle.vin||'',mileage:vehicle.mileage,color:vehicle.color,doors:vehicle.doors,seatbelts:vehicle.seatbelts,wheelchairRamp:vehicle.wheelchairRamp};this.loadVehicleReference(vehicle.year,vehicle.make,vehicle.model)}
 askDriverStatus(driver:User){this.driverStatusTarget={id:driver.id,name:driver.name,active:driver.active}}
 confirmDriverStatus(){const target=this.driverStatusTarget;if(!target)return;this.api.act(()=>this.api.request(`/drivers/${target.id}/status`,'PUT',{active:!target.active}),target.active?this.i18n.text('driverBlockedSuccess'):this.i18n.text('driverUnblockedSuccess')).then(ok=>{if(ok)this.driverStatusTarget=null})}
 askDelete(kind:'driver'|'vehicle',id:number,label:string){this.deleteTarget={kind,id,label}}
 confirmDelete(){const target=this.deleteTarget;if(!target)return;this.api.act(()=>this.api.request(`/${target.kind==='driver'?'drivers':'vehicles'}/${target.id}`,'DELETE'),target.kind==='driver'?this.i18n.text('driverRemoved'):this.i18n.text('vehicleRemoved')).then(ok=>{if(ok){if(target.kind==='driver'&&this.editingDriverId===target.id)this.newDriver();if(target.kind==='vehicle'&&this.editingVehicleId===target.id)this.newVehicle();this.deleteTarget=null}})}
 loadVehicleReference(year?:number|null,make?:string,model?:string){this.referenceBusy=true;this.api.vehicleReference(year,make,model).then(data=>{if(!year&&!make&&!model)this.catalogYears=data.years;this.catalogMakes=data.makes;this.catalogModels=data.models;this.catalogEngineTypes=data.engineTypes}).finally(()=>this.referenceBusy=false)}
 onVehicleYearChange(year:number|null){this.vehicleForm.make='';this.vehicleForm.model='';this.vehicleForm.engineType='';this.catalogModels=[];this.catalogEngineTypes=[];this.loadVehicleReference(year)}
 onVehicleMakeChange(make:string){this.vehicleForm.model='';this.vehicleForm.engineType='';this.catalogEngineTypes=[];this.loadVehicleReference(this.vehicleForm.year,make)}
 onVehicleModelChange(model:string){this.vehicleForm.engineType='';this.loadVehicleReference(this.vehicleForm.year,this.vehicleForm.make,model)}
 pendingDocuments:PendingDocument[]=[];
 documentRevision=0;
 get fr(){return this.i18n.language()==='fr'}
 get addingInsurance(){return this.pendingDocuments.some(d=>d.insurance)}
 addDocument(insurance=false){this.pendingDocuments.push({insurance,expires:'',file:null,description:insurance?'Vehicle insurance':'',requestId:''})}
 chooseDocument(doc:PendingDocument,event:Event){
   const field=event.target as HTMLInputElement;
   const file=field.files?.[0];
   doc.file=null;
   doc.requestId='';
   this.api.error.set('');
   if(!file)return;
   if(!file.size || file.size>10*1024*1024 || !['application/pdf','image/jpeg','image/png'].includes(file.type)){
     field.value='';
     this.api.error.set(this.fr?'Choisissez un PDF, JPEG ou PNG de 10 Mo maximum.':'Choose a PDF, JPEG or PNG up to 10 MB.');
     return;
   }
   doc.file=file;
 }
 saveVehicle(){
   if(this.pendingDocuments.some(d=>!d.file || !d.description.trim())){
     this.api.error.set(this.fr?'Ajoutez un fichier et une description pour chaque document.':'Choose a file and enter a description for each document.');
     return;
   }
   const body={year:Number(this.vehicleForm.year),make:this.vehicleForm.make,model:this.vehicleForm.model,color:this.vehicleForm.color,doors:this.vehicleForm.doors,seatbelts:Number(this.vehicleForm.seatbelts),wheelchairRamp:this.vehicleForm.wheelchairRamp,licensePlate:this.vehicleForm.licensePlate.trim(),vin:this.vehicleForm.vin.trim(),engineType:this.vehicleForm.engineType,mileage:this.vehicleForm.mileage===null?null:Number(this.vehicleForm.mileage)};const path=this.editingVehicleId?`/vehicles/${this.editingVehicleId}`:'/vehicles';const method=this.editingVehicleId?'PUT':'POST';
   this.api.act(async()=>{
     const vehicle=await this.api.request<Vehicle>(path,method,body);
     this.editingVehicleId=vehicle.id;
     while(this.pendingDocuments.length){
       const doc=this.pendingDocuments[0];
       try{
         doc.requestId ||= crypto.randomUUID();
         await this.api.upload('/vehicles/'+vehicle.id+'/documents',doc.file!,{description:doc.description.trim(),requestId:doc.requestId,...(doc.insurance?{insurance:'true',expires:doc.expires}:{})});
       }catch(e){
         throw new Error((this.fr?'Véhicule enregistré. Réessayez les documents restants. ':'Vehicle saved. Retry the remaining documents. ')+String(e));
       }
       this.pendingDocuments.shift();
       this.documentRevision++;void this.api.refreshCare();
     }
     this.newVehicle();
   },this.editingVehicleId?this.i18n.text('vehicleSaved'):this.i18n.text('vehicleAdded'));
 }
 assignDriver(){if(!this.assignmentDriverId||!this.assignmentVehicleId)return;this.api.act(()=>this.api.request(`/vehicles/${this.assignmentVehicleId}/assignDriver/${this.assignmentDriverId}`,'POST'),'Driver assigned to vehicle.').then(ok=>{if(ok){this.assignmentDriverId=null;this.assignmentVehicleId=null}})}
 unassign(vehicle:Vehicle){this.api.act(()=>this.api.request(`/vehicles/${vehicle.id}/driver`,'DELETE'),'Driver unassigned.')} 
}
