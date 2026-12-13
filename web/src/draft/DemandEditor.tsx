import { useEffect, useState } from 'react'
import { readJson, asApiError } from '../api/http'
import { useSessionManager } from '../session/SessionContext'
import type { Roster, ShiftType, Tagged } from './draftApi'
import { datesOf, offDays } from './requirementTemplate'

interface Row { teamId: string | null; shiftTypeId: string; requiredCount: number; offdayCount: number | null }
interface Override { date: string; teamId: string | null; shiftTypeId: string; requiredCount: number }
interface Plan { rows: Row[]; overrides: Override[] }
interface Template { revision: number; rows: Row[] }
export function DemandEditor({ wardId, month, roster, teams, onSaved, disabled }: { wardId: string; month: string; roster: Tagged<Roster> | null; teams: Record<string,string>; onSaved: () => Promise<void>; disabled: boolean }) {
 const manager=useSessionManager()
 const [loaded,setLoaded]=useState<{ shifts: ShiftType[]; template: Template; plan: Plan; off: Set<string> } | null>(null)
 const [plan,setPlan]=useState<Plan>({rows:[],overrides:[]})
 const [attempt,setAttempt]=useState(0)
 const [busy,setBusy]=useState(false), [notice,setNotice]=useState(''), [preview,setPreview]=useState(false)
 const [date,setDate]=useState(month+'-01'), [weekend,setWeekend]=useState(false), [release,setRelease]=useState<string[]>([])
 const base='/wards/'+encodeURIComponent(wardId)
 useEffect(()=>{
  let live=true
  Promise.all([manager.authorizedFetch(base+'/shift-types').then(r=>readJson<{items:ShiftType[]}>(r)),manager.authorizedFetch(base+'/demand-template').then(r=>readJson<Template>(r)),roster ? manager.authorizedFetch('/rosters/'+roster.value.rosterId+'/demand-plan').then(r=>readJson<Plan>(r)) : Promise.resolve(null), manager.authorizedFetch(base+'/holiday-calendar?month='+month).then(r=>readJson<{days: import('./draftApi').HolidayDay[];publicHolidays:import('./draftApi').HolidayDay[]}>(r))]).then(([types,template,snapshot,calendar])=>{
   if(!live)return
   const shifts=types.items.filter(s=>s.active && s.kind!=='OTHER')
   let current=snapshot?.rows.length ? snapshot : {rows:template.rows,overrides:[]}
   // Existing drafts without metadata retain every saved day's demand as an explicit exception.
   if(roster && !snapshot?.rows.length && roster.value.slots.length){
    const rows:Row[]=[], overrides:Override[]=[]
    for(const slot of roster.value.slots){
     if(!rows.some(r=>r.teamId===(slot.teamId??null)&&r.shiftTypeId===slot.shiftTypeId)) rows.push({teamId:slot.teamId??null,shiftTypeId:slot.shiftTypeId,requiredCount:0,offdayCount:null})
     let o=overrides.find(o=>o.date===slot.date&&o.teamId===(slot.teamId??null)&&o.shiftTypeId===slot.shiftTypeId)
     if(!o){o={date:slot.date,teamId:slot.teamId??null,shiftTypeId:slot.shiftTypeId,requiredCount:0};overrides.push(o)}o.requiredCount++
    }current={rows,overrides}
   }
   if(!current.rows.length)current={rows:(Object.keys(teams).length?Object.keys(teams):[null]).flatMap(teamId=>shifts.map(s=>({teamId,shiftTypeId:s.shiftTypeId,requiredCount:0,offdayCount:null}))),overrides:[]}
   setLoaded({shifts,template,plan:current,off:offDays(month,calendar.days,calendar.publicHolidays)});setPlan(current);setWeekend(current.rows.some(r=>r.offdayCount!=null))
  },()=>{if(live)setNotice('필요 인원 설정을 불러오지 못했어요.')})
  return()=>{live=false}
 },[manager,base,roster?.value.rosterId,month,attempt]) // eslint-disable-line react-hooks/exhaustive-deps
 const baseline=(r:Row,d:string)=>loaded?.off.has(d) ? r.offdayCount??r.requiredCount : r.requiredCount
 const total=datesOf(month).reduce((sum,d)=>sum+plan.rows.reduce((n,r)=>n+(plan.overrides.find(o=>o.date===d&&o.teamId===r.teamId&&o.shiftTypeId===r.shiftTypeId)?.requiredCount??baseline(r,d)),0),0)
 const invalid=plan.rows.some(r=>!Number.isInteger(r.requiredCount)||r.requiredCount<0||r.requiredCount>100||r.offdayCount!=null&&(!Number.isInteger(r.offdayCount)||r.offdayCount<0||r.offdayCount>100))||plan.overrides.some(o=>!Number.isInteger(o.requiredCount)||o.requiredCount<0||o.requiredCount>100)||total>10000
 const changes=roster ? datesOf(month).flatMap(date=>plan.rows.map(r=>{
  const before=roster.value.slots.filter(s=>s.date===date&&(s.teamId??null)===r.teamId&&s.shiftTypeId===r.shiftTypeId).length
  const after=plan.overrides.find(o=>o.date===date&&o.teamId===r.teamId&&o.shiftTypeId===r.shiftTypeId)?.requiredCount??baseline(r,date)
  return {date,row:r,before,after}
 })).filter(c=>c.before!==c.after):[]
 const label=(r:Row)=> (r.teamId ? teams[r.teamId]??'삭제된 팀' : '병동 전체')+' '+(loaded?.shifts.find(s=>s.shiftTypeId===r.shiftTypeId)?.code??'근무')
 const change=(index:number,patch:Partial<Row>)=>{setPreview(false);setPlan(p=>({...p,rows:p.rows.map((r,i)=>i===index?{...r,...patch}:r)}))}
 const override=(r:Row,n:number)=>setPlan(p=>({...p,overrides:[...p.overrides.filter(o=>!(o.date===date&&o.teamId===r.teamId&&o.shiftTypeId===r.shiftTypeId)),{date,teamId:r.teamId,shiftTypeId:r.shiftTypeId,requiredCount:n}]}))
 const save=async(defaults:boolean)=>{
  if(!loaded||busy||disabled||invalid)return
  setBusy(true);setNotice('')
  try{
   const path=defaults?base+'/demand-template':'/rosters/'+roster!.value.rosterId+'/demand-plan'
   const response=await manager.authorizedFetch(path,{method:'PUT',headers:{'Content-Type':'application/json',...(!defaults?{'If-Match':roster!.etag}:{})},body:JSON.stringify(defaults?{revision:loaded.template.revision,rows:plan.rows}:{plan,releaseSlotIds:release})})
   const result=await readJson<Template>(response)
   if(defaults)setLoaded(l=>l?{...l,template:result}:l)
   else {setPreview(false);setRelease([]);setLoaded(l=>l?{...l,plan}:l);await onSaved()}
   setNotice(defaults?'다음 달부터 사용할 기본값을 저장했어요.':'이번 달 필요 인원을 저장했어요.')
  }catch(e){const code=asApiError(e).code;setNotice(code==='ASSIGNMENTS_EXIST'?'줄일 인원에 배치가 있어요. 해제할 배치를 선택해 주세요. 고정 배치는 먼저 직접 고정을 해제해 주세요.':code==='STALE_ROSTER_REVISION'||code==='STAFF_EDIT_STALE'?'다른 곳에서 설정이 바뀌었어요. 입력을 확인하고 최신 설정을 다시 불러와 주세요.':'저장하지 못했어요. 입력값과 연결을 확인해 주세요.')}
  finally{setBusy(false)}
 }
 const locked=disabled||busy||!loaded
 return <section className="card demand-editor" aria-label="월 기본 인원과 날짜 예외"><h2>팀별 기본 인원</h2>
  <fieldset disabled={locked}><legend className="sr-only">필요 인원 입력</legend>
  <div className="demand-table"><table><thead><tr><th>팀 · 근무</th><th>매일</th>{weekend&&<th>주말·공휴일</th>}</tr></thead><tbody>{plan.rows.map((r,i)=><tr key={r.teamId+':'+r.shiftTypeId}><th scope="row">{label(r)}</th><td><input aria-label={label(r)+' 기본 인원'} type="number" min={0} max={100} value={r.requiredCount} onChange={e=>change(i,{requiredCount:Number(e.target.value)})}/></td>{weekend&&<td><input aria-label={label(r)+' 휴일 인원'} type="number" min={0} max={100} value={r.offdayCount??r.requiredCount} onChange={e=>change(i,{offdayCount:Number(e.target.value)})}/></td>}</tr>)}</tbody></table></div>
  {invalid&&<p role="alert">필요 인원은 0~100명, 월 전체는 10,000칸 이내로 입력해 주세요.</p>}<p role="status" aria-label="필요 인원 합계">월 전체 {total}칸</p><p>병동 하루 합계 {plan.rows.reduce((n,r)=>n+r.requiredCount,0)}명</p>
  <label className="check"><input type="checkbox" checked={weekend} onChange={e=>{setWeekend(e.target.checked);if(!e.target.checked)setPlan(p=>({...p,rows:p.rows.map(r=>({...r,offdayCount:null}))}))}}/>주말·공휴일 기준 따로 설정</label>
  <button className="secondary" disabled={invalid} onClick={()=>void save(true)}>다음 달 기본값 저장</button>
  {roster && <button className="secondary" disabled={!loaded?.template.rows.length} onClick={() => {
    if (!loaded) return
    const rows = [...loaded.template.rows]
    for (const row of plan.rows) if (plan.overrides.some(o => o.teamId === row.teamId && o.shiftTypeId === row.shiftTypeId) && !rows.some(r => r.teamId === row.teamId && r.shiftTypeId === row.shiftTypeId)) rows.push({ ...row, requiredCount: 0, offdayCount: null })
    setPlan(p => ({ ...p, rows })); setPreview(false)
  }}>저장된 기본값 가져오기</button>}
  {roster&&<><details><summary>날짜별 예외 · {new Set(plan.overrides.map(o=>o.date)).size}일</summary>
   <div className="demand-dates">{datesOf(month).map(d=><button type="button" key={d} className="secondary" aria-pressed={date===d} onClick={()=>setDate(d)}>{Number(d.slice(-2))}{plan.overrides.some(o=>o.date===d)?' •':''}</button>)}</div>
   <h3>{date}</h3>{plan.rows.map(r=><label className="field" key={r.teamId+':'+r.shiftTypeId}>{label(r)}<input type="number" min={0} max={100} value={plan.overrides.find(o=>o.date===date&&o.teamId===r.teamId&&o.shiftTypeId===r.shiftTypeId)?.requiredCount??baseline(r,date)} onChange={e=>override(r,Number(e.target.value))}/></label>)}
   <button className="secondary" onClick={()=>setPlan(p=>({...p,overrides:p.overrides.filter(o=>o.date!==date)}))}>이 날짜 기본값으로 되돌리기</button>
  </details><button disabled={invalid || total===0} onClick={()=>setPreview(true)}>이번 달 적용 미리보기</button>
  {preview&&<section aria-label="인원 변경 미리보기"><h3>{month} 적용</h3><p>날짜·팀·근무 {changes.length}건 변경 · 예외 {plan.overrides.length}건 유지</p><details><summary>변경 인원 확인</summary><ul>{changes.map(c=><li key={c.date+label(c.row)}>{c.date} {label(c.row)} · {c.before}명 → {c.after}명</li>)}</ul></details>
   <details><summary>인원 감소 시 해제할 배치 선택</summary>{roster.value.slots.filter(s=>s.assignment&&changes.some(c=>c.after<c.before&&s.date===c.date&&(s.teamId??null)===c.row.teamId&&s.shiftTypeId===c.row.shiftTypeId)).map(s=><label className="check" key={s.slotId}><input type="checkbox" disabled={s.assignment?.locked} checked={release.includes(s.slotId)} onChange={e=>setRelease(ids=>e.target.checked?[...ids,s.slotId]:ids.filter(id=>id!==s.slotId))}/>{s.date} {s.shiftCode} · {s.assignment?.displayName}{s.assignment?.locked?' · 고정':''}</label>)}</details>
   <button onClick={()=>void save(false)}>확인하고 이번 달 적용</button></section>}</>}
  </fieldset>{notice&&<p role="status">{notice}</p>}{!loaded&&notice&&<button className="secondary" onClick={()=>setAttempt(n=>n+1)}>다시 불러오기</button>}
 </section>
}
