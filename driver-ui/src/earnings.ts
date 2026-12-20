import { Component, inject, OnInit } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { CommonModule } from '@angular/common';
import { Api } from './api';
import { I18n, TranslatePipe } from './i18n';
import { IonIcon } from '@ionic/angular/standalone';
import { addIcons } from 'ionicons';
import { refreshOutline } from 'ionicons/icons';

@Component({selector:'driver-earnings',standalone:true,imports:[CommonModule,FormsModule,TranslatePipe,IonIcon],template:`
 <div class="page-heading"><div><div class="eyebrow">{{'driver'|tr}}</div><h1>{{'earnings'|tr}}</h1><p>{{'earningsHint'|tr}}</p></div><button type="button" class="icon-button earnings-refresh" (click)="load()" [attr.aria-label]="'refresh'|tr" [title]="'refresh'|tr"><ion-icon name="refresh-outline" /></button></div>
 <form class="history-filters driver-earnings-filters" (ngSubmit)="$event.preventDefault(); load(0)"><label>{{'dateFrom'|tr}}<input type="date" name="from" [(ngModel)]="from"></label><label>{{'dateTo'|tr}}<input type="date" name="to" [(ngModel)]="to"></label><button class="primary-action" type="button" (click)="load(0)">{{'search'|tr}}</button><button class="secondary-action" type="button" (click)="clear()">{{'clear'|tr}}</button></form>
 <div class="metrics"><div><span>{{'completedRides'|tr}}</span><strong>{{data?.completedRides||0}}</strong></div><div><span>{{'payoutsRecorded'|tr}}</span><strong>{{data?.paidXofUnits==null?'—':i18n.formatCfa(data.paidXofUnits)}}</strong></div></div>
 <section class="earnings-table driver-payout-table"><h2>{{'payoutsRecorded'|tr}}</h2><div class="driver-payout-scroll"><div class="driver-payout-row driver-payout-head"><strong>{{'dateFrom'|tr}} – {{'dateTo'|tr}}</strong><strong>Paid date</strong><strong>{{'amount'|tr}}</strong><strong>{{'payoutMethod'|tr}}</strong><strong>{{'paymentReference'|tr}}</strong></div><div class="driver-payout-row" *ngFor="let payout of data?.payouts"><span>{{payout.periodFrom}} – {{payout.periodTo}}</span><span>{{payout.paidAt|date:'mediumDate':'UTC'}}</span><strong>{{payout.amountXof==null?'—':i18n.formatCfa(payout.amountXof)}}</strong><span>{{payout.method}}</span><span>{{payout.reference}}</span></div></div><p class="empty compact" *ngIf="!data?.payouts?.length">{{'noPayouts'|tr}}</p><div class="driver-payout-pagination"><label>{{'rowsPerPage'|tr}}<select [(ngModel)]="size" (ngModelChange)="load(0)"><option [ngValue]="5">5</option><option [ngValue]="10">10</option><option [ngValue]="20">20</option></select></label><span>{{(page+1)}} / {{data?.payoutPages||1}} · {{data?.payoutTotal||0}}</span><button class="secondary-action" type="button" (click)="load(page-1)" [disabled]="page<=0">{{'previous'|tr}}</button><button class="secondary-action" type="button" (click)="load(page+1)" [disabled]="page+1>=(data?.payoutPages||0)">{{'nextPage'|tr}}</button></div></section>`})
export class DriverEarnings implements OnInit {
 api=inject(Api); i18n=inject(I18n); data:any=null; from=''; to=''; page=0;size=5;
 constructor(){addIcons({refreshOutline})}
 ngOnInit(){void this.load()}
 async load(page=0){this.page=Math.max(0,page);const query=new URLSearchParams({page:String(this.page),size:String(this.size)});if(this.from)query.set('from',this.from);if(this.to)query.set('to',this.to);try{this.data=await this.api.request<any>('/earnings/driver?'+query)}catch(e){this.api.error.set(e instanceof Error?e.message:this.i18n.text('couldNotLoad'))}}
 clear(){this.from='';this.to='';void this.load(0)}
}
