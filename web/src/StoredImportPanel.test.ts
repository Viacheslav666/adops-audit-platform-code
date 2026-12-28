import {describe,it,expect} from 'vitest';
import {ApiError} from './api';
import {definiteNoStoredPanelFailure} from './StoredImportPanel';
import {evaluatorV1,evaluatorV17,evaluatorV18,evaluatorV19,evaluatorV20,evaluatorV21,evaluatorV22,evaluatorV23,evaluatorV24,evaluatorV25,evaluatorV26,evaluatorV27,evaluatorV28} from './storedImport';
const p='20000000-0000-0000-0000-000000000001',path='/api/v1/projects/'+p+'/stored-import-runs';
describe('strict V18 lost launch response preserves reference-only pending attempt',()=>{
 it('only exact validated POST rejection to this project clears the pending reference',()=>{
 const exact=new ApiError(409,'STORED_PLAN_STALE',{method:'POST',path},true);
 for(const rev of [evaluatorV17,evaluatorV18,evaluatorV19,evaluatorV20,evaluatorV21,evaluatorV22,evaluatorV23,evaluatorV24,evaluatorV25,evaluatorV26,evaluatorV27,evaluatorV28]){
 expect(definiteNoStoredPanelFailure(exact,rev,p)).toBe(true);
 for(const error of [new ApiError(409,'STORED_PLAN_STALE',{method:'POST',path},false),new ApiError(409,'STORED_PLAN_STALE',{method:'GET',path},true),new ApiError(409,'STORED_PLAN_STALE',{method:'POST',path:path+'/alias'},true),new ApiError(409,'STORED_PLAN_STALE',{method:'POST',path:path.replace(p,'30000000-0000-0000-0000-000000000001')},true),new ApiError(409,'STORED_PLAN_STALE'),new ApiError(409,'IDEMPOTENCY_CONFLICT',{method:'POST',path},true),new ApiError(503,'STORED_PLAN_STALE',{method:'POST',path},true),Error('lost response')])expect(definiteNoStoredPanelFailure(error,rev,p)).toBe(false)
 }
 expect(definiteNoStoredPanelFailure(new ApiError(409,'STORED_PLAN_STALE'),evaluatorV1,p)).toBe(true)
 })
});
