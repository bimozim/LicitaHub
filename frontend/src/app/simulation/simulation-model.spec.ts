import { emptyDetails, invalidStep, templates } from './simulation-model';

describe('simulation input', () => {
  it('provides six editable illustrative models with valid line items', () => {
    expect(templates).toHaveLength(6);
    for (const template of templates) {
      const details = { ...emptyDetails(), items: structuredClone(template.items) };
      expect(details.items.length).toBeGreaterThan(0);
      expect(invalidStep(details)).toBeUndefined();
      details.items[0].estimate = -1;
      expect(invalidStep(details)?.step).toBe(2);
      expect(template.items[0].estimate).toBeGreaterThan(0);
    }
  });
  it('points to the pricing step for fractional cents or a 100 percent tax', () => {
    const details = emptyDetails();
    details.expenses = 0.001;
    expect(invalidStep(details)?.step).toBe(3);
    details.expenses = 0;
    details.taxPercent = 100;
    expect(invalidStep(details)?.step).toBe(3);
  });
  it('requires a valid competitor and permits a zero price and a full reduction', () => {
    const details = emptyDetails();
    details.discountPercent = 100;
    details.competitors.push({ name: '', price: 0 });
    expect(invalidStep(details)?.step).toBe(4);
    details.competitors[0].name = 'Concorrente fictício A';
    expect(invalidStep(details)).toBeUndefined();
  });
});
