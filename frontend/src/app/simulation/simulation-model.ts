export type Mode = 'FICTIONAL' | 'COMPANY';
export type Status = 'DRAFT' | 'READY' | 'ARCHIVED';
export interface Item {
  lot: string;
  name: string;
  quantity: number;
  estimate: number;
  unitCost: number;
  offer: number;
}
export interface Competitor {
  name: string;
  price: number;
}
export interface Details {
  source: 'MANUAL' | 'ILLUSTRATIVE_TEMPLATE' | 'PNCP_PUBLIC';
  procedure: string;
  object: string;
  notes: string;
  requirements: string;
  items: Item[];
  expenses: number;
  taxPercent: number;
  discountPercent: number;
  competitors: Competitor[];
}
export interface Summary {
  id: string;
  mode: Mode;
  status: Status;
  version: number;
  title: string;
  updatedAt: string;
}
export interface Scenario {
  revenue: string;
  totalCost: string;
  tax: string;
  profit: string;
  margin: string | null;
}
export interface Bid {
  name: string;
  own: boolean;
  price: string;
  rank: number;
}
export interface Result {
  estimatedValue: string;
  breakEven: string;
  base: Scenario;
  reduced: Scenario;
  ranking: Bid[];
  reducedRanking: Bid[];
}
export interface Saved {
  summary: Summary;
  workspaceId: string;
  createdAt: string;
  details: Details;
  result: Result;
  sourcePncpProcurementId: string | null;
}

export const emptyDetails = (): Details => ({
  source: 'MANUAL',
  procedure: '',
  object: '',
  notes: '',
  requirements: '',
  items: [],
  expenses: 0,
  taxPercent: 0,
  discountPercent: 0,
  competitors: [],
});

interface Template {
  name: string;
  conditions: string;
  items: Item[];
}
function item(
  name: string,
  quantity: number,
  estimate: number,
  unitCost: number,
  offer: number,
): Item {
  return { lot: 'Lote 1', name, quantity, estimate, unitCost, offer };
}
export const templates: Template[] = [
  {
    name: 'Equipamentos de informática',
    conditions: 'Entrega única em 30 dias.',
    items: [item('Notebook', 8, 3600, 2400, 3200), item('Monitor', 12, 900, 650, 810)],
  },
  {
    name: 'Mobiliário administrativo',
    conditions: 'Montagem incluída no local.',
    items: [
      item('Mesa de trabalho', 12, 650, 410, 590),
      item('Cadeira giratória', 12, 780, 550, 700),
    ],
  },
  {
    name: 'Materiais hospitalares',
    conditions: 'Entrega parcelada em três remessas.',
    items: [item('Caixa de luvas', 40, 30, 18, 25), item('Pacote de compressas', 60, 12, 7, 10)],
  },
  {
    name: 'Materiais de consumo',
    conditions: 'Frete por conta do fornecedor.',
    items: [item('Resma de papel', 80, 28, 19, 24), item('Caixa de canetas', 15, 42, 27, 36)],
  },
  {
    name: 'Serviços de tecnologia',
    conditions: 'Medição por hora executada.',
    items: [
      item('Hora de suporte', 60, 110, 72, 98),
      item('Hora de implantação', 16, 180, 104, 150),
    ],
  },
  {
    name: 'Obras e engenharia',
    conditions: 'Insumos e mão de obra incluídos.',
    items: [item('Pintura por m²', 200, 36, 22, 30), item('Revestimento por m²', 40, 95, 69, 86)],
  },
];

export function invalidStep(details: Details): { step: number; message: string } | undefined {
  // Decimal inputs use the same scale and bounds as the API's BigDecimal DTO.
  const fits = (value: number, max: number, scale: number) =>
    Number.isFinite(value) && value >= 0 && value <= max && Number(value.toFixed(scale)) === value;
  for (const [index, item] of details.items.entries()) {
    if (
      !item.name.trim() ||
      !item.lot.trim() ||
      !fits(item.quantity, 999999999999.9999, 4) ||
      item.quantity === 0 ||
      !fits(item.estimate, 99999999.99, 2)
    ) {
      return {
        step: 2,
        message: `Revise o item ${index + 1}: nome, lote, quantidade positiva (até quatro casas) e estimativa (até centavos).`,
      };
    }
    if (!fits(item.unitCost, 99999999.99, 2) || !fits(item.offer, 99999999.99, 2))
      return {
        step: 3,
        message: `Confira o custo e a oferta do item ${index + 1}. Use valores de 0 a 99.999.999,99 com até duas casas.`,
      };
  }
  if (!fits(details.expenses, 9999999999.99, 2) || !fits(details.taxPercent, 99.99, 2))
    return {
      step: 3,
      message:
        'Confira as despesas e o percentual de tributos (0 a 99,99%). Use até duas casas decimais.',
    };
  if (
    !fits(details.discountPercent, 100, 2) ||
    details.competitors.some((bid) => !bid.name.trim() || !fits(bid.price, 999999999999.99, 2))
  )
    return {
      step: 4,
      message:
        'Informe uma redução de 0 a 100% e nome e preço para cada concorrente. Use até duas casas decimais.',
    };
  return undefined;
}
