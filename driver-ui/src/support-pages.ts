import {PhoneSettings} from './phone';
import { SafetyContacts } from './safety';
import { LocationSharing } from "./location-sharing";
import { Component, inject } from '@angular/core';
import { CommonModule } from '@angular/common';
import { IonIcon } from '@ionic/angular/standalone';
import { addIcons } from 'ionicons';
import { settingsOutline, helpCircleOutline, callOutline, mailOutline, shieldCheckmarkOutline, medicalOutline, flameOutline } from 'ionicons/icons';
import { TranslatePipe } from './i18n';

addIcons({ settingsOutline, helpCircleOutline, callOutline, mailOutline, shieldCheckmarkOutline, medicalOutline, flameOutline });
const supportStyles = `
  :host{display:block}.support-page{max-width:940px;margin:0 auto;padding:4px 0 44px;color:var(--ink)}
  .support-heading{display:flex;align-items:center;gap:16px;margin:0 0 28px;padding-bottom:22px;border-bottom:1px solid var(--line)}
  .support-heading h1{font-size:30px;letter-spacing:-.035em;margin:0}.support-heading p,.support-card p{color:var(--muted);margin:7px 0 0;line-height:1.55}
  .support-heading-icon{display:grid;place-items:center;width:54px;height:54px;border-radius:16px;background:#e5f2ee;color:#087c66;font-size:25px}
  .support-card{background:var(--ion-background-color,#fff);border:1px solid var(--line);border-radius:12px;padding:24px;margin:0 0 18px;box-shadow:0 8px 24px #1528200a}
  .support-card h2{font-size:18px;margin:0}.support-card-title{display:flex;align-items:flex-start;gap:13px;margin-bottom:18px}.support-card-title>ion-icon{font-size:22px;color:#087c66;margin-top:1px}
  .support-card-title p{font-size:14px}.support-row{display:flex;align-items:center;justify-content:space-between;gap:16px;border-top:1px solid var(--line);padding:16px 0;font-weight:600;color:var(--ink)}
  button.support-row{width:100%;border-left:0;border-right:0;border-bottom:0;background:transparent;text-align:left}.support-switch{flex:0 0 44px;width:44px;height:25px;padding:3px;background:#aab7b2;border-radius:99px;transition:background .15s}
  .support-switch span{display:block;width:19px;height:19px;background:#fff;border-radius:50%;transition:transform .15s;box-shadow:0 1px 3px #0003}.support-switch.on{background:#087c66}.support-switch.on span{transform:translateX(19px)}
  .support-row input[type=checkbox]{flex:0 0 19px;width:19px;height:19px;accent-color:#087c66}.support-note{font-size:13px;margin:2px 0 16px!important}
  ion-button{--padding-start:18px;--padding-end:18px}
  .support-grid{display:grid;grid-template-columns:1fr 1fr;align-items:stretch;gap:18px}.support-grid .support-card{margin:0;height:100%}
  .support-action{display:flex;align-items:center;gap:14px;min-height:68px;padding:13px 12px;margin-top:10px;border:1px solid var(--line);border-radius:9px;color:var(--ink);text-decoration:none;transition:border-color .15s,background .15s,transform .15s}
  .support-action>ion-icon{font-size:21px;color:#087c66;flex:0 0 26px}.support-action strong,.support-action small{display:block}.support-action small{font-size:13px;color:var(--muted);margin-top:4px}
  .support-action:hover{border-color:#9bc9bb;background:#f4f9f7;text-decoration:none;transform:translateY(-1px)}.support-action.unavailable{opacity:.76;background:color-mix(in srgb,var(--surface) 65%,transparent)}
  .safety-card{border-top:3px solid #087c66}
  .emergency-backdrop{position:fixed;inset:0;z-index:1000;display:grid;place-items:center;padding:18px;background:#08120fb8;backdrop-filter:blur(3px)}
  .emergency-dialog{width:min(100%,500px);max-height:calc(100dvh - 36px);overflow:auto;padding:24px;border:1px solid var(--line);border-radius:16px;background:var(--ion-background-color,#fff);color:var(--ink);box-shadow:0 24px 80px #0004}
  .emergency-dialog-heading{display:flex;align-items:flex-start;gap:12px;margin-bottom:8px}.emergency-dialog-heading>div{flex:1}.emergency-dialog-heading h2{margin:0;font-size:21px}.emergency-dialog-heading p{margin:6px 0 0;color:var(--muted);font-size:14px;line-height:1.45}
  .emergency-close{display:grid;place-items:center;flex:0 0 38px;width:38px;height:38px;border:1px solid var(--line);border-radius:9px;background:transparent;color:var(--ink);font-size:24px;cursor:pointer}
  .emergency-contact{display:flex;align-items:center;gap:13px;min-height:70px;margin-top:10px;padding:12px;border:1px solid var(--line);border-radius:11px;background:var(--surface);color:var(--ink);text-decoration:none;transition:background .15s,border-color .15s}
  .emergency-contact>ion-icon:first-child{font-size:23px;color:#087c66;flex:0 0 28px}.emergency-contact-copy{flex:1}.emergency-contact-copy strong,.emergency-contact-copy small{display:block}.emergency-contact-copy small{margin-top:4px;color:var(--muted);font-size:13px}.emergency-contact .call-label{display:flex;align-items:center;gap:5px;color:#087c66;font-size:13px;font-weight:700;white-space:nowrap}.emergency-contact .call-label ion-icon{font-size:17px}
  .emergency-contact:hover,.emergency-contact:focus-visible{background:#eff8f4;border-color:#8abfae;text-decoration:none;outline:none}.emergency-disclaimer{margin:14px 0 0;color:var(--muted);font-size:12px;line-height:1.45}
  .emergency-trigger{width:100%;text-align:left;font:inherit;cursor:pointer;background:transparent}.emergency-trigger:hover{background:#f4f9f7}
  :host-context(.dark-mode) .emergency-dialog{background:#182523;border-color:var(--line)}:host-context(.dark-mode) .emergency-contact{background:#202e2b}:host-context(.dark-mode) .emergency-contact:hover,:host-context(.dark-mode) .emergency-contact:focus-visible,:host-context(.dark-mode) .emergency-trigger:hover{background:#263c36;border-color:#54766c}:host-context(.dark-mode) .emergency-contact>ion-icon:first-child,:host-context(.dark-mode) .emergency-contact .call-label{color:#83d7c0}
  @media(max-width:480px){.emergency-dialog{padding:18px;border-radius:14px}.emergency-contact{gap:9px;padding:10px}.emergency-contact .call-label{font-size:12px}}
  :host-context(.dark-mode) .support-heading-icon{background:#223b35;color:#83d7c0}
  :host-context(.dark-mode) .support-card{background:var(--ion-background-color,#182523);border-color:var(--line);box-shadow:none}
  :host-context(.dark-mode) .support-card-title>ion-icon,:host-context(.dark-mode) .support-action>ion-icon{color:#83d7c0}
  :host-context(.dark-mode) .support-action{color:var(--ink)}
  :host-context(.dark-mode) .support-action:hover{background:#20322e;border-color:#54766c}
  @media(max-width:700px){.support-grid{grid-template-columns:1fr}.support-page{padding-top:2px}.support-heading{margin-bottom:20px}.support-heading h1{font-size:27px}.support-card{padding:20px}}
  @media(max-width:420px){.support-card{padding:17px}.support-heading-icon{width:48px;height:48px;border-radius:13px}}
`;

@Component({
  standalone: true,
  imports: [PhoneSettings,SafetyContacts,CommonModule, IonIcon, TranslatePipe],
  styles: [supportStyles,`
    .toggle-line{display:flex;align-items:center;justify-content:space-between;gap:16px}
    .toggle-line h2{margin:0;font-size:18px}
    .toggle-line button{flex:0 0 52px;background:#687879;border-radius:24px;padding:4px;height:30px}
    .toggle-line button:before{content:"";display:block;width:22px;height:22px;background:white;border-radius:50%}
    .toggle-line button[aria-checked=true]{background:#08725d}
    .toggle-line button[aria-checked=true]:before{transform:translateX(22px)}
    .toggle-line button:disabled{opacity:.65}
    .toggle-line button:focus-visible{outline:3px solid var(--accent,#08725d);outline-offset:4px}
  `],
  template: `
    <section class="support-page">
      <header class="support-heading"><span class="support-heading-icon"><ion-icon name="settings-outline" /></span><div><h1>{{'settings'|tr}}</h1></div></header>
      <article class="support-card">
        <div class="toggle-line">
         <h2 id="location-label">{{gps.fr?'Partage de position':'Location Sharing'}}</h2>
         <button type="button" id="location-toggle" role="switch" aria-labelledby="location-label" aria-describedby="location-info"
          [attr.aria-checked]="gps.enabled()" [disabled]="gps.busy()||!gps.status()||(gps.enabled()&&(gps.status()==='ONLINE'||gps.activeRide()))"
          (click)="gps.save(!gps.enabled())"></button>
        </div>
        <p id="location-info">{{gps.fr?'La répartition voit votre position en ligne. Vos passagers la voient dès l’acceptation et jusqu’à la fin de la course. Aucun suivi en pause ou hors ligne.':'Dispatch sees your location while you’re online. Passengers see it from acceptance until the ride ends or is released. Tracking stops on break or offline.'}}</p>
        <p *ngIf="gps.activeRide()">{{gps.fr?'Terminez ou libérez la course avant de désactiver le partage.':'Finish or release your ride before disabling sharing.'}}</p>
        <p *ngIf="!gps.activeRide()&&gps.status()==='ONLINE'">{{gps.fr?'Passez hors ligne pour désactiver le partage.':'Go offline to turn off sharing.'}}</p>
        <p *ngIf="gps.enabled()&&gps.status()!=='ONLINE'">{{gps.fr?'Sélectionnez En ligne et autorisez la localisation.':'Select Online above and allow location access.'}}</p>
      </article>
      <phone-settings/>
      <safety-contacts/>
    </section>`
})
export class SettingsPage {gps=inject(LocationSharing)}

@Component({
  standalone: true,
  imports: [CommonModule, IonIcon, TranslatePipe],
  styles: [supportStyles],
  template: `
    <section class="support-page">
      <header class="support-heading"><span class="support-heading-icon"><ion-icon name="help-circle-outline" /></span><div><h1>{{'help'|tr}}</h1><p>{{'helpIntro'|tr}}</p></div></header>
      <section class="support-grid"><article class="support-card">
        <h2>{{'rideSupport'|tr}}</h2><p>{{'rideSupportIntro'|tr}}</p>
        <a class="support-action" *ngIf="supportEmail; else noEmail" [href]="'mailto:'+supportEmail"><ion-icon name="mail-outline"/><span><strong>{{'reportProblem'|tr}}</strong><small>{{'reportProblemHelp'|tr}}</small></span></a>
        <ng-template #noEmail><div class="support-action unavailable"><ion-icon name="mail-outline"/><span><strong>{{'reportProblem'|tr}}</strong><small>{{'contactNotConfigured'|tr}}</small></span></div></ng-template>
        <a class="support-action" href="tel:+22376224531"><ion-icon name="call-outline"/><span><strong>{{'callDispatcher'|tr}}</strong><small>+223 76 22 45 31</small></span></a>
      </article>
      <article class="support-card safety-card"><div class="support-card-title"><ion-icon name="shield-checkmark-outline"/><div><h2>{{'safety'|tr}}</h2><p>{{'safetyIntro'|tr}}</p></div></div>
        <button class="support-action emergency-trigger" type="button" (click)="emergencyDialogOpen=true"><ion-icon name="call-outline"/><span><strong>{{'callEmergencyServices'|tr}}</strong><small>{{'emergencyMaliNumbers'|tr}}</small></span></button>
      </article></section>
      <div class="emergency-backdrop" *ngIf="emergencyDialogOpen" (click)="emergencyDialogOpen=false">
        <section class="emergency-dialog" role="dialog" aria-modal="true" aria-labelledby="emergency-dialog-title" (click)="$event.stopPropagation()">
          <header class="emergency-dialog-heading"><div><h2 id="emergency-dialog-title">{{'emergencyMaliTitle'|tr}}</h2><p>{{'emergencyMaliPrompt'|tr}}</p></div><button class="emergency-close" type="button" [attr.aria-label]="'closeDialog'|tr" (click)="emergencyDialogOpen=false">×</button></header>
          <a class="emergency-contact" href="tel:17"><ion-icon name="shield-checkmark-outline"/><span class="emergency-contact-copy"><strong>{{'policeEmergency'|tr}}</strong><small>17</small></span><span class="call-label">{{'tapToCall'|tr}}<ion-icon name="call-outline"/></span></a>
          <a class="emergency-contact" href="tel:15"><ion-icon name="medical-outline"/><span class="emergency-contact-copy"><strong>{{'medicalEmergency'|tr}}</strong><small>15</small></span><span class="call-label">{{'tapToCall'|tr}}<ion-icon name="call-outline"/></span></a>
          <a class="emergency-contact" href="tel:18"><ion-icon name="flame-outline"/><span class="emergency-contact-copy"><strong>{{'fireEmergency'|tr}}</strong><small>18</small></span><span class="call-label">{{'tapToCall'|tr}}<ion-icon name="call-outline"/></span></a>
          <p class="emergency-disclaimer">{{'emergencyCapacityNote'|tr}}</p>
        </section>
      </div>
    </section>`
})
export class HelpPage {
  private config = globalThis as any;
  supportEmail = String(this.config.__AIRPORT_SUPPORT_EMAIL__ || '').trim();
  dispatchPhone = '+22376224531';
  emergencyDialogOpen = false;
}
