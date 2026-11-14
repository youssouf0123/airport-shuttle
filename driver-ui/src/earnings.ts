import { Component, inject, OnInit } from '@angular/core';
import { CommonModule } from '@angular/common';
import { Api } from './api';
import { I18n, TranslatePipe, MoneyPipe } from './i18n';

@Component({selector:'driver-earnings',standalone:true,imports:[CommonModule,TranslatePipe,MoneyPipe],template:`
 <div class="page-heading"><div><div class="eyebrow">{{'driver'|tr}}</div><h1>{{'earnings'|tr}}</h1><p>{{'earningsHint'|tr}}</p></div><button class="secondary-action" (click)="load()">{{'refresh'|tr}}</button></div>
 <div class="metrics"><div><span>{{'completedRides'|tr}}</span><strong>{{data?.completedRides||0}}</strong></div><div><span>{{'grossFares'|tr}}</span><strong>{{(data?.grossCents||0)|money:data?.grossXof}}</strong></div><div><span>{{'estimatedEarnings'|tr}}</span><strong *ngIf="data?.sharePercent!==null && data?.sharePercent!==undefined; else noShare">{{data?.estimatedEarnedCents|money:data?.estimatedEarnedXof}}</strong><ng-template #noShare><strong>—</strong></ng-template><small *ngIf="data?.sharePercent!==null && data?.sharePercent!==undefined">{{data?.sharePercent}}% {{'driverShare'|tr}}</small></div><div><span>{{'payoutsRecorded'|tr}}</span><strong>{{data?.paidUsdUnits|money:data?.paidXofUnits}}</strong></div></div>
 <p class="message" *ngIf="data && (data.sharePercent===null || data.sharePercent===undefined)">{{'shareNotSet'|tr}}</p>
 <section class="earnings-table"><h2>{{'monthlyEarnings'|tr}}</h2><div class="earnings-row earnings-head"><strong>{{'month'|tr}}</strong><strong>{{'completedRides'|tr}}</strong><strong>{{'grossFares'|tr}}</strong></div><div class="earnings-row" *ngFor="let row of data?.months"><span>{{row.month}}</span><span>{{row.rides}}</span><strong>{{row.grossCents|money:row.grossXof}}</strong></div><p class="empty compact" *ngIf="!data?.months?.length">{{'noEarnings'|tr}}</p><small>{{'earningsDisclaimer'|tr}}</small></section>`})
export class DriverEarnings implements OnInit {
 api=inject(Api); i18n=inject(I18n); data:any=null;
 ngOnInit(){void this.load()}
 async load(){try{this.data=await this.api.request<any>('/earnings/driver')}catch(e){this.api.error.set(e instanceof Error?e.message:this.i18n.text('couldNotLoad'))}}
}
