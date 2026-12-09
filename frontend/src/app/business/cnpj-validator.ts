import { AbstractControl, ValidationErrors } from '@angular/forms';

export function cnpjValidator(control: AbstractControl): ValidationErrors | null {
  const value = String(control.value ?? '').replace(/[./\-\s]/g, '').toUpperCase();
  if (!/^[A-Z0-9]{12}[0-9]{2}$/.test(value) || new Set(value).size === 1) return { cnpj: true };
  const digit = (part: string) => {
    let sum = 0;
    let weight = 2;
    for (let index = part.length - 1; index >= 0; index--) {
      sum += (part.charCodeAt(index) - 48) * weight;
      weight = weight === 9 ? 2 : weight + 1;
    }
    const remainder = sum % 11;
    return remainder < 2 ? 0 : 11 - remainder;
  };
  return digit(value.slice(0, 12)) === Number(value[12]) && digit(value.slice(0, 13)) === Number(value[13]) ? null : { cnpj: true };
}
