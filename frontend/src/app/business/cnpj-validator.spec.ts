import { FormControl } from '@angular/forms';
import { cnpjValidator } from './cnpj-validator';

describe('cnpjValidator', () => {
  it('accepts numeric and official alphanumeric formats with valid check digits', () => {
    expect(cnpjValidator(new FormControl('04.252.011/0001-10'))).toBeNull();
    expect(cnpjValidator(new FormControl('12.ABC.345/01DE-35'))).toBeNull();
  });

  it('rejects repeated values and invalid check digits', () => {
    expect(cnpjValidator(new FormControl('00.000.000/0000-00'))).toEqual({ cnpj: true });
    expect(cnpjValidator(new FormControl('12.ABC.345/01DE-36'))).toEqual({ cnpj: true });
  });
});
