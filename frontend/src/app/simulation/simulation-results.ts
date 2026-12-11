import { ChangeDetectionStrategy, Component, input } from '@angular/core';
import { Result } from './simulation-model';

const currency = new Intl.NumberFormat('pt-BR', { style: 'currency', currency: 'BRL' });
@Component({
  changeDetection: ChangeDetectionStrategy.Eager,
  selector: 'app-simulation-results',
  template: ` <h3>Comparação de cenários</h3>
    <p>
      Valor de referência dos itens: {{ money(result().estimatedValue) }}. Preço de equilíbrio da
      proposta completa: <strong>{{ money(result().breakEven) }}</strong>.
    </p>
    <div class="scroll">
      <table>
        <thead>
          <tr>
            <th>Indicador estimado</th>
            <th>Preço ofertado</th>
            <th>Com redução de {{ discount() }}%</th>
          </tr>
        </thead>
        <tbody>
          @for (metric of metrics; track metric.key) {
            <tr>
              <th>{{ metric.label }}</th>
              @for (s of [result().base, result().reduced]; track $index) {
                <td [class.loss]="metric.key === 'profit' && s.profit.startsWith('-')">
                  {{ money(s[metric.key]) }}
                </td>
              }
            </tr>
          }
          <tr>
            <th>Margem sobre a receita</th>
            @for (s of [result().base, result().reduced]; track $index) {
              <td [class.loss]="s.profit.startsWith('-')">
                {{ s.margin === null ? 'Sem receita' : s.margin.replace('.', ',') + '%' }}
              </td>
            }
          </tr>
        </tbody>
      </table>
    </div>
    <h3>Classificação educacional por menor preço total</h3>
    <p>
      Empates compartilham a posição. A classificação não avalia habilitação jurídica nem determina
      vencedor oficial.
    </p>
    <div class="scroll">
      <table>
        <thead>
          <tr>
            <th>Proposta</th>
            <th>Preço base</th>
            <th>Posição base</th>
            <th>Posição com redução</th>
          </tr>
        </thead>
        <tbody>
          @for (bid of result().ranking; track $index) {
            <tr>
              <th>{{ bid.name }}{{ bid.own ? '' : ' (fictício)' }}</th>
              <td>{{ money(bid.price) }}</td>
              <td>{{ bid.rank }}º</td>
              <td>{{ reducedRank(bid.own, bid.price) }}º</td>
            </tr>
          }
        </tbody>
      </table>
    </div>
    <p>
      Tributos estimados sobre a receita. Totais de cada item e tributos são arredondados ao
      centavo, com meio centavo para cima. O equilíbrio é arredondado para cima.
    </p>`,
  styleUrl: './simulator-page.scss',
})
export class SimulationResults {
  readonly result = input.required<Result>();
  readonly discount = input.required<number>();
  readonly metrics = [
    { key: 'revenue', label: 'Receita' },
    { key: 'tax', label: 'Tributos incluídos no custo' },
    { key: 'totalCost', label: 'Custo total' },
    { key: 'profit', label: 'Lucro ou prejuízo' },
  ] as const;
  money(value: string) {
    // Intl accepts a decimal string without converting its significand to a JS double.
    return (currency.format as unknown as (decimal: string) => string)(value);
  }
  reducedRank(own: boolean, price: string) {
    return this.result().reducedRanking.find(
      (bid) => bid.own === own && (own || bid.price === price),
    )?.rank;
  }
}
