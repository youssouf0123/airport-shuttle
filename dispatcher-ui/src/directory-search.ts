import { Component, EventEmitter, Input, Output } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { TranslatePipe } from './i18n';

@Component({
  selector:'directory-search', standalone:true, imports:[FormsModule,TranslatePipe],
  template:`
    <form role="search" [attr.aria-label]="label" (ngSubmit)="searched.emit(query.trim())">
      <div>
        <input type="search" name="query" maxlength="190" autocomplete="off"
          [attr.aria-label]="label" [placeholder]="hint" [ngModel]="query" (ngModelChange)="change($event)">
        @if (query || applied) {
          <button type="button" class="reset" [attr.aria-label]="'clearFilters'|tr"
            [title]="'clearFilters'|tr" (click)="change('')">
            <svg width="16" height="16" viewBox="0 0 16 16" aria-hidden="true"><path d="M4 4L12 12M12 4L4 12"/></svg>
          </button>
        }
      </div>
      <button type="submit" class="find" [attr.aria-label]="label">
        <svg width="17" height="17" viewBox="0 0 20 20" aria-hidden="true">
          <circle cx="8.5" cy="8.5" r="6.2"/><path d="M13 13l5 5"/>
        </svg>
        <span>{{'search'|tr}}</span>
      </button>
    </form>
  `,
  styles:[`
    :host{display:block;container-type:inline-size}
    form{display:flex;gap:9px;margin:14px 0;align-items:center}
    div{position:relative;flex:0 1 260px;min-width:0}
    input{width:100%;height:42px;min-height:42px;border:1px solid var(--line);background:var(--surface);color:var(--ink);border-radius:10px;padding:0 34px 0 12px;font-size:14px}
    input::placeholder{color:var(--muted)}
    input::-webkit-search-cancel-button{display:none}
    button{display:inline-flex;align-items:center;justify-content:center;border:none;cursor:pointer}
    svg{fill:none;stroke:currentColor;stroke-width:1.8;stroke-linecap:round}
    .find{height:42px;gap:8px;padding:0 16px;border-radius:10px;background:#06745f;color:#fff;font-size:14px;font-weight:600;transition:background .15s}
    .find:hover{background:#055d4d}
    .find:active{background:#044c40}
    .reset{position:absolute;right:3px;top:5px;width:32px;height:32px;border-radius:50%;color:var(--muted);background:transparent}
    .reset:hover{background:var(--line);color:var(--ink)}
    input:focus,button:focus-visible{outline:2px solid #159e82;outline-offset:2px}
    @container (max-width:340px){.find{padding:0;width:42px;flex:none}.find span{display:none}div{flex:1}}
    @media(max-width:700px){input{font-size:16px}}
  `]
})
export class DirectorySearch {
  @Input() label='';
  @Input() hint='';
  @Input() set applied(value:string){this.current=value;this.query=value}
  get applied(){return this.current}
  @Output() searched=new EventEmitter<string>();
  private current='';
  query='';
  change(text:string){
    this.query=text;
    if(!text && this.applied)this.searched.emit('');
  }
}
