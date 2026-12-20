import { Component, HostListener, inject, OnDestroy, OnInit } from '@angular/core';
import { CommonModule } from '@angular/common';
import { IonIcon } from '@ionic/angular/standalone';
import { Api } from './api';
import { I18n } from './i18n';

interface Snapshot {
  requests:number; serverErrors:number; slowRequests:number; averageMs:number;
  poolActive:number; poolWaiting:number; poolLimit:number; poolIdle:number;
  heapUsed:number; heapMax:number; uptimeSeconds:number; minuteErrors:number; minuteSlow:number; failedPayments:number; stalledPayments:number;
}

@Component({
 selector:'system-health',standalone:true,imports:[CommonModule,IonIcon],
 styleUrl:'./system-health.css',template:`
 <div class="page-heading">
   <div><div class="eyebrow">{{fr?'Exploitation':'Operations'}}</div><h1>{{fr?'État du système':'System health'}}</h1></div>
   <button type="button" [disabled]="loading" (click)="refresh()" [attr.aria-label]="fr?'Actualiser':'Refresh'">
     <ion-icon name="refresh-outline" aria-hidden="true"/>
   </button>
 </div>
 <section class="summary" [class.warning]="failed||warning" role="status">
   <b>{{failed?(fr?'Connexion impossible':'Connection unavailable'):warning?(fr?'À surveiller':'Needs attention'):data?(fr?'Service en ligne':'Service online'):(fr?'Vérification…':'Checking…')}}</b>
   <span *ngIf="checked">{{fr?'Dernière mesure':'Last successful check'}} · {{checked|date:'mediumTime'}}</span>
 </section>
 <p *ngIf="failed">{{fr?'Données non actualisées. Nouvelle tentative automatique.':'The last check failed. Any values below are stale. Retrying automatically.'}}</p>
 <ng-container *ngIf="data as m">
   <div class="panels">
    <section>
     <h2>{{fr?'Base de données':'Database connections'}}</h2>
     <strong>{{m.poolActive}} / {{m.poolLimit}}</strong>
     <progress [value]="m.poolActive" [max]="m.poolLimit" [attr.aria-label]="fr?'Connexions actives':'Active connections'"></progress>
     <p>{{m.poolIdle}} {{fr?'inactives':'idle'}} · {{m.poolWaiting}} {{fr?'en attente':'waiting'}}</p>
    </section>
    <section>
     <h2>{{fr?'Mémoire Java':'Java heap'}}</h2>
     <strong>{{mb(m.heapUsed)}} / {{mb(m.heapMax)}} {{fr?'Mio':'MiB'}}</strong>
     <progress [value]="m.heapUsed" [max]="m.heapMax" [attr.aria-label]="fr?'Mémoire utilisée':'Heap used'"></progress>
     <p>{{fr?'Durée de fonctionnement':'Uptime'}} · {{uptime(m.uptimeSeconds)}}</p>
    </section>
   </div>
   <section>
    <h2>{{fr?'Requêtes depuis le démarrage':'Requests since startup'}}</h2>
    <dl>
     <div><dt>{{fr?'Total des requêtes':'Total requests'}}</dt><dd>{{m.requests|number}}</dd></div>
     <div><dt>{{fr?'Temps moyen':'Average response time'}}</dt><dd>{{m.averageMs}} ms</dd></div>
     <div><dt>{{fr?'Erreurs serveur':'Server errors'}}</dt><dd>{{m.serverErrors|number}}</dd></div>
     <div><dt>{{fr?'Durée ≥ 1 seconde':'Taking ≥ 1 second'}}</dt><dd>{{m.slowRequests|number}}</dd></div>
    </dl>
    <p *ngIf="m.uptimeSeconds>=60">{{fr?'Dernière minute complète':'Last complete minute'}} · {{m.minuteErrors}} {{fr?'erreurs':'errors'}} · {{m.minuteSlow}} {{fr?'requêtes lentes':'slow requests'}}</p>
   </section>
   <section><h2>{{fr?'Paiements et remboursements':'Payments and refunds'}}</h2>
    <p *ngIf="m.uptimeSeconds<60">{{fr?'Première vérification en attente':'Waiting for first check'}}</p>
    <dl *ngIf="m.uptimeSeconds>=60">
     <div><dt>{{fr?'Échecs récents (15 min)':'Recent failures (15 min)'}}</dt><dd>{{m.failedPayments}}</dd></div>
     <div><dt>{{fr?'En attente depuis plus de 1 h':'Pending for over an hour'}}</dt><dd>{{m.stalledPayments}}</dd></div>
    </dl></section>
 </ng-container>`
})
export class SystemHealth implements OnInit, OnDestroy {
 private api=inject(Api);
 private i18n=inject(I18n);
 private timer?:ReturnType<typeof setInterval>;
 data?:Snapshot;
 checked?:Date;
 loading=false;
 failed=false;
 get fr(){return this.i18n.language()==='fr'}
 get warning(){const m=this.data;return !!m&&(m.failedPayments>0||m.stalledPayments>0||m.poolWaiting>0||m.minuteErrors>=3||m.minuteSlow>=10)}
 mb(bytes:number){return Math.round(bytes/1048576)}
 uptime(seconds:number){return Math.floor(seconds/3600)+' h '+Math.floor(seconds%3600/60)+' min'}
 ngOnInit(){void this.refresh();this.timer=setInterval(()=>void this.refresh(),30000)}
 ngOnDestroy(){clearInterval(this.timer)}
 @HostListener('document:visibilitychange')
 async refresh(){
  if(this.loading||document.hidden)return;
  this.loading=true;
  try{
   this.data=await this.api.request<Snapshot>('/operations/metrics');
   this.checked=new Date();
   this.failed=false;
  }catch{this.failed=true}
  finally{this.loading=false}
 }
}
