import {Component,inject,HostListener,OnInit,OnDestroy} from '@angular/core';
import {CommonModule} from '@angular/common';
import {LocationSharing,Duty} from './location-sharing';
import {Router} from '@angular/router';




@Component({selector:'driver-availability',standalone:true,imports:[CommonModule],
 styles:[`
 :host{display:block;margin-bottom:18px}
 section,.choices{display:flex;align-items:center;flex-wrap:wrap;gap:10px}
 section{padding:14px 16px;background:var(--surface);color:var(--ink);border:1px solid var(--line);border-radius:16px}
 .choices{gap:4px;padding:4px;border:1px solid var(--line);border-radius:13px}
 button{font:inherit;font-weight:600;font-size:.88rem;min-height:42px;border-radius:9px;padding:7px 12px;color:inherit;background:transparent}
 button[aria-pressed=true]{background:#08725d;color:white}
 button[aria-pressed=true].pause{background:#935515}
 button[aria-pressed=true].off{background:#495668}
 button:disabled{opacity:.65}
 .expiry{display:grid;gap:4px;flex:1 0 100%;padding:12px;border-radius:12px;font-size:14px;line-height:1.45;color:#714600;background:#fff3cf}
 .expiry.blocked{background:#ffe7ec;color:#8e1433}
 :host-context(.dark-mode) .expiry{background:#392d18;color:#ffe49e}
 :host-context(.dark-mode) .expiry.blocked{background:#40232d;color:#ffbfcd}
 .share{display:flex;align-items:center;gap:8px;margin-left:auto;color:var(--ink);font-size:14px}
 .share:before{content:'';width:10px;height:10px;border-radius:50%;background:#19ae76}
 .confirm-dialog button.primary{background:#08725d;color:white;padding:10px 16px}
 small{display:block;flex-basis:100%;line-height:1.45;color:var(--muted)}
 @media(max-width:640px){.choices{width:100%}.choices button{flex:1;padding:6px 3px}.share{width:100%}}
 `],template:`
 <section>
  <div class="expiry" *ngFor="let w of gps.warnings()" [class.blocked]="w.expired" role="status">
    <strong>{{w.license?(fr?'Permis de conduire':'Driver license'):(fr?'Assurance du véhicule':'Vehicle insurance')}} ·
     {{w.expired?(fr?'Expiré le':'Expired'):(fr?'Expire le':'Expires')}} {{w.date}}</strong>
    <span *ngIf="w.expired">{{fr?'Nouvelles courses bloquées.':'New rides blocked.'}}</span>
    <span>{{w.license?(fr?'Contactez la répartition pour renouveler votre permis.':'Contact dispatch to update your license.'):(fr?'Contactez la répartition pour renouveler l’assurance ou changer de véhicule.':'Contact dispatch to renew insurance or switch vehicles.')}}</span>
  </div>
  <strong>{{fr?'Disponibilité':'Availability'}}</strong>
  <div class="choices">
   <button *ngFor="let d of options" [disabled]="gps.busy()||!gps.status()||(d==='ONLINE'&&gps.restricted()&&!gps.documents()?.onRoute)||(gps.activeRide()&&d!=='ONLINE')" [attr.aria-pressed]="gps.status()===d"
    [class.pause]="d==='BREAK'" [class.off]="d==='OFFLINE'" (click)="gps.change(d)">{{labels[d][fr?1:0]}}</button>
  </div>
  <strong class="share" *ngIf="gps.fix()">{{fr?'Partage de position actif':'Location sharing active'}}</strong>
  <button *ngIf="gps.native&&gps.status()==='ONLINE'&&!gps.background()" (click)="gps.disclosure.set(true)">{{fr?'Activer le suivi en arrière-plan':'Enable background location'}}</button>
  <small role="status">{{gps.message()||(gps.background()?(fr?'Suivi en arrière-plan actif':'Background location active'):gps.activeRide()?(fr?'Terminez ou libérez la course avant de quitter le service.':'Finish or release your ride before going off duty.'):gps.status()==='ONLINE'?(fr?'Gardez cette page ouverte pour partager votre position.':'Keep this page visible to share your location.'):'')}}</small>
 </section>
 <div class="confirm-backdrop" *ngIf="gps.disclosure()">
  <section class="confirm-dialog" role="dialog" aria-modal="true" aria-labelledby="background-title">
   <h2 id="background-title">{{fr?'Partager votre position en arrière-plan ?':'Share your location in the background?'}}</h2>
   <p>{{fr?'En ligne, Shuttle Driver collecte votre position GPS même quand l’application est en arrière-plan ou le téléphone verrouillé. Elle est transmise à la répartition pour les courses et aux passagers après acceptation. Le suivi cesse en pause ou hors ligne.':'While online, Shuttle Driver collects GPS location even in the background or with the screen locked. Dispatch uses it for assignments and passengers see it after acceptance. Going on break or offline stops tracking.'}}</p>
   <div class="confirm-dialog-actions">
    <button (click)="gps.disclosure.set(false)">{{fr?'Annuler':'Cancel'}}</button>
    <button class="primary" (click)="gps.allowBackground()">{{fr?'Autoriser et continuer':'Allow and continue'}}</button>
   </div>
  </section>
 </div>
 <div class="confirm-backdrop" *ngIf="gps.prompt()" (click)="gps.prompt.set(false)">
  <section class="confirm-dialog" role="dialog" aria-modal="true" aria-labelledby="gps-title" (click)="$event.stopPropagation()">
   <h2 id="gps-title">{{fr?'Partage de position requis':'Location sharing required'}}</h2>
   <p>{{fr?'Activez le partage dans les paramètres avant de passer en ligne.':'Turn on location sharing in Settings before going online.'}}</p>
   <div class="confirm-dialog-actions">
    <button (click)="gps.prompt.set(false)">{{fr?'Annuler':'Cancel'}}</button>
    <button class="primary" (click)="settings()">{{fr?'Ouvrir les paramètres':'Go to Settings'}}</button>
   </div>
  </section>
 </div>`})
export class Availability implements OnInit,OnDestroy {
 gps=inject(LocationSharing);
 private router=inject(Router);
 get fr(){return this.gps.fr}
 options:Duty[]=['ONLINE','BREAK','OFFLINE'];
 labels={ONLINE:['Online','En ligne'],BREAK:['On break','En pause'],OFFLINE:['Offline','Hors ligne']};
 ngOnInit(){this.gps.start()}
 ngOnDestroy(){this.gps.stop()}
 @HostListener('document:visibilitychange')
 visible(){if(!document.hidden)this.gps.tick()}
 async settings(){
  this.gps.prompt.set(false);
  await this.router.navigateByUrl('/settings');
  document.getElementById('location-toggle')?.focus();
 }
}
