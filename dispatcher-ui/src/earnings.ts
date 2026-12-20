import { positions, Position } from './staff-positions';
import { FleetPage } from './fleet-page';
import { DirectoryPages } from './directory-pages';
import { Component, inject, OnInit } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { IonIcon } from '@ionic/angular/standalone';
import { addIcons } from 'ionicons';
import { refreshOutline } from 'ionicons/icons';
import { Api } from './api';
import { I18n, TranslatePipe, MoneyPipe } from './i18n';

interface StaffRecipient {id:number; name:string; position:Position; title:string|null}

@Component({selector:'dispatcher-earnings',standalone:true,imports:[CommonModule,FormsModule,TranslatePipe,MoneyPipe,IonIcon,DirectoryPages],template:`
 <div class="page-heading"><div><div class="eyebrow">{{'operations'|tr}}</div><h1>{{'earnings'|tr}}</h1><p>{{'earningsHint'|tr}}</p></div><button type="button" class="icon-button earnings-refresh" (click)="load()" [attr.aria-label]="'refresh'|tr" [title]="'refresh'|tr"><ion-icon name="refresh-outline" /></button></div>
 <form class="earnings-filter" (ngSubmit)="loadReport()">
  <label>{{'searchDriver'|tr}}<input name="search" [(ngModel)]="search" [placeholder]="'searchDriverPlaceholder'|tr"></label>
  <label>{{'dateFrom'|tr}}<input name="from" type="date" [(ngModel)]="from"></label>
  <label>{{'dateTo'|tr}}<input name="to" type="date" [(ngModel)]="to"></label>
  <div class="earnings-filter-actions"><button class="primary-action" type="submit" [disabled]="api.busy()">{{'search'|tr}}</button><button class="secondary-action" type="button" (click)="clearFilters()">{{'clearFilters'|tr}}</button></div>
 </form>
 <section class="earnings-table"><h2>{{'driverEarnings'|tr}}</h2><div class="earnings-row earnings-row-five earnings-head"><strong>{{'driver'|tr}}</strong><strong>{{'completedRides'|tr}}</strong><strong>{{'grossFares'|tr}}</strong><strong>{{'payoutsRecorded'|tr}}</strong><strong>{{'driverRating'|tr}}</strong></div><div class="earnings-row earnings-row-five" *ngFor="let row of report?.drivers"><strong>{{row.driverName}}</strong><span>{{row.completedRides}}</span><span>{{row.grossCents|money:row.grossXof}}</span><span>{{row.paidXofUnits==null?'—':i18n.formatCfa(row.paidXofUnits)}}</span><span *ngIf="row.ratingCount">★ {{row.averageRating|number:'1.1-1'}} ({{row.ratingCount}})</span><span *ngIf="!row.ratingCount">{{'noRatings'|tr}}</span></div><p class="earnings-empty" *ngIf="report && !report.drivers?.length">{{'noDriverEarnings'|tr}}</p><div class="earnings-pagination" *ngIf="report"><label>{{'rowsPerPage'|tr}}<select [ngModel]="reportSize" (ngModelChange)="changeReportSize($event)" [ngModelOptions]="{standalone:true}"><option [ngValue]="5">5</option><option [ngValue]="10">10</option><option [ngValue]="20">20</option></select></label><span>{{report.page+1}} / {{report.totalPages || 1}} · {{report.totalElements}}</span><div><button type="button" class="secondary-action" (click)="setReportPage(reportPage-1)" [disabled]="reportPage<=0">{{'previous'|tr}}</button><button type="button" class="secondary-action" (click)="setReportPage(reportPage+1)" [disabled]="reportPage+1>=report.totalPages">{{'nextPage'|tr}}</button></div></div></section>
 <section class="payout-entry"><h2>{{'recordPayout'|tr}}</h2><form ngNativeValidate (ngSubmit)="recordPayout()">
   <label>{{fr?'Type de bénéficiaire':'Recipient type'}}
     <select name="recipientType" [ngModel]="recipientType" (ngModelChange)="changeRecipient($event)" [disabled]="api.busy()">
       <option value="DRIVER">{{'driver'|tr}}</option>
       <option value="STAFF">{{fr?'Personnel':'Staff'}}</option>
     </select>
   </label>
   <label *ngIf="recipientType==='DRIVER'">{{'driver'|tr}}
     <select name="driver" [(ngModel)]="payout.driverId" required>
       <option [ngValue]="null">{{'selectDriver'|tr}}</option>
       <option *ngFor="let driver of api.drivers()" [ngValue]="driver.id">{{driver.name}}</option>
     </select>
   </label>
   <label *ngIf="recipientType==='STAFF'">{{fr?'Membre du personnel':'Staff member'}}
     <select name="staffId" [(ngModel)]="staffId" [disabled]="staff.loading || api.busy()" required>
       <option [ngValue]="null">{{fr?'Choisir un membre':'Select staff member'}}</option>
       <option *ngFor="let member of staff.result.rows" [ngValue]="member.id">{{staffLabel(member)}}</option>
     </select>
   </label>
   <ng-container *ngIf="recipientType==='STAFF'">
     <directory-pages *ngIf="staff.result.total>staff.size" [total]="staff.result.total" [page]="staff.result.page"
       [size]="staff.size" [loading]="staff.loading" (go)="staffId=null;staff.load($event)" (resize)="staffId=null;staff.resize($event)"></directory-pages>
     <p role="alert" *ngIf="staff.error">{{staff.error}}</p>
     <p *ngIf="!staff.loading && !staff.error && !staff.result.count">{{fr?'Ajoutez un membre actif dans la section Personnel.':'Add an active staff member in the Staff section first.'}}</p>
   </ng-container>
   <label>{{'dateFrom'|tr}}<input name="from" type="date" [(ngModel)]="payout.from" required></label><label>{{'dateTo'|tr}}<input name="to" type="date" [(ngModel)]="payout.to" required></label><label>{{'currency'|tr}}<select name="currency" [(ngModel)]="payout.currency"><option value="USD">USD</option><option value="XOF">CFA</option></select></label><label>{{'paymentAmount'|tr}}<input name="amount" type="number" [min]="payout.currency==='USD' ? 0.01 : 1" [step]="payout.currency==='USD' ? '0.01' : '1'" [(ngModel)]="payout.amount" required></label><label>{{'payoutMethod'|tr}}<select name="method" [(ngModel)]="payout.method" required><option value="Mobile Money">Mobile Money</option><option value="Cash">Cash</option><option value="Bank Transfer">Bank Transfer</option></select></label><button class="primary-action" [disabled]="api.busy() || previewing || !recipientId || !payout.amount || (recipientType==='STAFF' && staff.loading)">{{settlement?.form===payoutKey()?(i18n.language()==='fr'?'Confirmer':'Confirm payout'):('recordPayout'|tr)}}</button>
   <p class="payout-review" *ngIf="settlement?.form===payoutKey()" role="status">
     <strong>{{recipientName}} · {{payout.currency==='XOF' ? i18n.formatCfa(payout.amount || 0) : (payout.amount|currency:'USD')}}</strong>
     <br>{{payout.from}} – {{payout.to}} · {{payout.method}}
     <br><ng-container *ngIf="recipientType==='DRIVER'">{{fr?'Ce paiement solde les courses terminées pendant cette période':'This payout settles unpaid rides completed in this period'}} · {{settlement?.rides}} {{'trips'|tr}}</ng-container>
     <ng-container *ngIf="recipientType==='STAFF'">{{fr?'Ce paiement sera inclus dans les frais de personnel.':'This payment will be included in staff costs.'}}</ng-container>
   </p>
   </form><small>{{'payoutManualNote'|tr}}</small></section>
 <section class="earnings-table"><h2>{{'payoutsRecorded'|tr}}</h2><div class="payout-search-controls">
   <label>{{fr?'Bénéficiaire':'Recipient'}}
     <select [(ngModel)]="payoutDriverFilter">
       <option value="">{{fr?'Tous les bénéficiaires':'All recipients'}}</option>
       <option value="STAFF">{{fr?'Personnel':'Staff'}}</option>
       <option value="DRIVER">{{'allDrivers'|tr}}</option>
       <optgroup [label]="'driver'|tr"><option *ngFor="let driver of api.drivers()" [value]="driver.id">{{driver.name}}</option></optgroup>
     </select>
   </label><label>{{'search'|tr}}<input [(ngModel)]="payoutSearch" [placeholder]="'payoutSearchPlaceholder'|tr"></label><label>{{'dateFrom'|tr}}<input type="date" [(ngModel)]="payoutFrom"></label><label>{{'dateTo'|tr}}<input type="date" [(ngModel)]="payoutTo"></label><div class="earnings-filter-actions"><button class="primary-action" type="button" (click)="loadPayouts()">{{'search'|tr}}</button><button class="secondary-action" type="button" (click)="clearPayoutFilters()">{{'clearFilters'|tr}}</button></div></div><div class="earnings-row earnings-head"><strong>{{fr?'Bénéficiaire':'Recipient'}}</strong><strong>{{'dateFrom'|tr}} – {{'dateTo'|tr}}</strong><strong>{{'paidAtLabel'|tr}}</strong><strong>{{'amount'|tr}}</strong><strong>{{'payoutMethod'|tr}}</strong><strong>{{'paymentReference'|tr}}</strong></div><div class="earnings-row" *ngFor="let p of payouts"><strong>{{p.recipientName || p.driverName}}<small class="recipient-label">{{p.recipientType==='STAFF'?(fr?'Personnel':'Staff'):('driver'|tr)}}</small></strong><span>{{p.fromDate}} – {{p.toDate}}</span><span>{{p.paidAt|date:'mediumDate':'UTC'}}</span><strong>{{p.currency==='XOF' ? i18n.formatCfa(p.amountUnits) : (p.amountUnits/100|currency:'USD')}}</strong><span>{{p.method}}</span><span>{{p.reference}}</span></div><p class="empty compact" *ngIf="payoutPage.totalElements===0">{{payoutSearch||payoutDriverFilter||payoutFrom||payoutTo ? ('noPayoutMatches'|tr) : ('noPayouts'|tr)}}</p><div class="earnings-pagination" *ngIf="payoutPage"><label>{{'rowsPerPage'|tr}}<select [ngModel]="payoutSize" (ngModelChange)="changePayoutSize($event)" [ngModelOptions]="{standalone:true}"><option [ngValue]="5">5</option><option [ngValue]="10">10</option><option [ngValue]="20">20</option></select></label><span>{{payoutPage.page+1}} / {{payoutPage.totalPages || 1}} · {{payoutPage.totalElements}}</span><div><button type="button" class="secondary-action" (click)="setPayoutPage(payoutPage.page-1)" [disabled]="payoutPage.page<=0">{{'previous'|tr}}</button><button type="button" class="secondary-action" (click)="setPayoutPage(payoutPage.page+1)" [disabled]="payoutPage.page+1>=payoutPage.totalPages">{{'nextPage'|tr}}</button></div></div></section>`,styles:[`
 .payout-review{grid-column:1/-1;background:var(--surface);color:var(--ink);border:1px solid var(--line);border-left:4px solid #159e82;border-radius:10px;padding:14px;line-height:1.6;margin:0}
 .recipient-label{display:block;color:var(--muted);margin-top:4px;font-weight:500}
 .payout-entry directory-pages{grid-column:1/-1}
 `]})
export class DispatcherEarnings implements OnInit {
 constructor(){addIcons({refreshOutline})}
 api=inject(Api);i18n=inject(I18n);report:any=null;payoutPage:any={page:0,size:5,totalElements:0,totalPages:0};payouts:any[]=[];search='';from='';to='';reportPage=0;reportSize=5;payoutPageIndex=0;payoutSize=5;payoutSearch='';payoutDriverFilter='';payoutFrom='';payoutTo='';
 payout={driverId:null as number|null,from:'',to:'',currency:'XOF',amount:null as number|null,method:'Mobile Money'};
 get fr(){return this.i18n.language()==='fr'}
 staff=new FleetPage<StaffRecipient>(this.api,'active-staff',20);
 staffId:number|null=null;
 recipientType:'DRIVER'|'STAFF'='DRIVER';
 previewing=false;
 get recipientId(){return this.recipientType==='STAFF'?this.staffId:this.payout.driverId}
 staffLabel(member:StaffRecipient){
   const title=member.title?.trim() || (member.position==='OTHER' ? '' : positions[member.position]?.[this.fr?1:0]);
   return title ? member.name+' – '+title : member.name;
 }
 get recipientName(){
   if(this.recipientType==='STAFF'){
     const member=this.staff.result.rows.find(m=>m.id===this.staffId);
     return member && this.staffLabel(member);
   }
   return this.api.drivers().find(d=>d.id===this.payout.driverId)?.name;
 }
 changeRecipient(type:'DRIVER'|'STAFF'){
   this.recipientType=type;
   this.settlement=null;
   this.staffId=null;
   this.payout.driverId=null;
   this.payout.amount=null;
   if(type==='STAFF')void this.staff.load(0);
 }
 ngOnInit(){void this.load()}
 async load(){if(this.recipientType==='STAFF'){this.staffId=null;this.settlement=null;void this.staff.load()}await Promise.all([this.loadReport(false),this.loadPayouts(false)])}
 async loadReport(resetPage=true){if(this.from&&this.to&&this.from>this.to){this.api.error.set(this.i18n.text('invalidDateRange'));return}if(resetPage)this.reportPage=0;const params=new URLSearchParams({page:String(this.reportPage),size:String(this.reportSize)});if(this.from)params.set('from',this.from);if(this.to)params.set('to',this.to);if(this.search.trim())params.set('search',this.search.trim());try{this.report=await this.api.request<any>('/earnings/dispatcher?'+params.toString())}catch(e){this.api.error.set(e instanceof Error?e.message:this.i18n.text('couldNotLoad'))}}
 async loadPayouts(resetPage=true){if(resetPage)this.payoutPageIndex=0;if(this.payoutFrom&&this.payoutTo&&this.payoutFrom>this.payoutTo){this.api.error.set(this.i18n.text('invalidDateRange'));return}const params=new URLSearchParams({page:String(this.payoutPageIndex),size:String(this.payoutSize)});if(this.payoutSearch.trim())params.set('search',this.payoutSearch.trim());if(this.payoutDriverFilter)params.set(['DRIVER','STAFF'].includes(this.payoutDriverFilter)?'recipientType':'driverId',this.payoutDriverFilter);if(this.payoutFrom)params.set('from',this.payoutFrom);if(this.payoutTo)params.set('to',this.payoutTo);try{this.payoutPage=await this.api.request<any>('/earnings/payouts?'+params.toString());this.payouts=this.payoutPage.content||[]}catch(e){this.api.error.set(e instanceof Error?e.message:this.i18n.text('couldNotLoad'))}}
 setReportPage(page:number){if(page<0||page>=this.report.totalPages)return;this.reportPage=page;void this.loadReport(false)}
 changeReportSize(size:number){this.reportSize=Number(size);void this.loadReport()}
 setPayoutPage(page:number){if(page<0||page>=this.payoutPage.totalPages)return;this.payoutPageIndex=page;void this.loadPayouts(false)}
 changePayoutSize(size:number){this.payoutSize=Number(size);void this.loadPayouts()}
 clearFilters(){this.search='';this.from='';this.to='';void this.loadReport()}
 clearPayoutFilters(){this.payoutSearch='';this.payoutDriverFilter='';this.payoutFrom='';this.payoutTo='';void this.loadPayouts()}
 settlement:{form:string;key:string;rides:number}|null=null;
 payoutKey(){return JSON.stringify([this.recipientType,this.staffId,this.payout])}
 private pendingPayout?:{form:string;requestId:string};
 async recordPayout(){
   if(this.api.busy() || this.previewing || !this.recipientId || !this.payout.amount || !this.recipientName)return;
   if(!this.payout.from || !this.payout.to || this.payout.from>this.payout.to){
     this.api.error.set(this.i18n.text('invalidDateRange'));
     return;
   }
   const form=this.payoutKey();
   if(this.settlement?.form!==form){
     this.api.error.set('');
     if(this.recipientType==='STAFF'){
       this.settlement={form,key:'',rides:0};
       return;
     }
     this.previewing=true;
     try{
       const params=new URLSearchParams({driverId:String(this.payout.driverId),from:this.payout.from,to:this.payout.to});
       const result=await this.api.request<{key:string;rides:number}>('/earnings/payouts/preview?'+params);
       if(this.payoutKey()!==form)return;
       if(result.rides===0){this.api.error.set(this.fr?'Aucun trajet à régler sur cette période.':'No unpaid rides in this period.');return}
       this.settlement={form,...result};
     }catch(e){this.api.error.set(e instanceof Error?e.message:this.i18n.text('couldNotLoad'))}
     finally{this.previewing=false}
     return;
   }
   const {driverId,...payment}=this.payout;
   const body=this.recipientType==='STAFF'?{...payment,staffId:this.staffId}
     :{...payment,driverId,settlementKey:this.settlement.key};
   const identity=JSON.stringify(body);
   if(this.pendingPayout?.form!==identity)this.pendingPayout={form:identity,requestId:crypto.randomUUID()};
   const {requestId}=this.pendingPayout;
   const ok=await this.api.act(()=>this.api.request('/earnings/payouts','POST',{...body,requestId}),this.i18n.text('payoutRecorded'));
   if(ok){
     this.pendingPayout=undefined;
     this.settlement=null;
     this.staffId=null;
     this.payout={driverId:null,from:'',to:'',currency:'XOF',amount:null,method:'Mobile Money'};
     this.payoutDriverFilter=this.payoutSearch=this.payoutFrom=this.payoutTo='';
     await Promise.all([this.loadPayouts(),this.loadReport(false)]);
   }
 }
}
