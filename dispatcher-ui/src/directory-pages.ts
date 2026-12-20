import { Component, EventEmitter, Input, Output } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { TranslatePipe } from './i18n';

@Component({
  selector:'directory-pages', standalone:true, imports:[FormsModule,TranslatePipe],
  template:`
    @if(total){
      <div>
        <label>{{'rowsPerPage'|tr}}
          <select [ngModel]="size" (ngModelChange)="resize.emit($event)">
            <option [ngValue]="5">5</option>
            <option [ngValue]="10">10</option>
            <option [ngValue]="20">20</option>
          </select>
        </label>
        <button type="button" class="secondary-action" [disabled]="loading || !page" (click)="go.emit(page-1)">{{'previous'|tr}}</button>
        <span>{{page+1}} / {{pages}}</span>
        <button type="button" class="secondary-action" [disabled]="loading || page+1>=pages" (click)="go.emit(page+1)">{{'nextPage'|tr}}</button>
      </div>
    }
  `,
  styles:[`
    div{display:flex;gap:8px;flex-wrap:wrap;align-items:center;margin:12px 0}
    label{display:flex;gap:8px;align-items:center;margin:0 auto 0 0}
    select{width:74px;color:var(--ink);background:var(--surface);min-height:40px}
    button.secondary-action{min-height:40px;width:auto}
    button:disabled{opacity:.5}
  `]
})
export class DirectoryPages {
  @Input() total=0;
  @Input() page=0;
  @Input() size=5;
  @Input() loading=false;
  @Output() resize=new EventEmitter<number>();
  @Output() go=new EventEmitter<number>();
  get pages(){return Math.ceil(this.total/this.size)}
}
