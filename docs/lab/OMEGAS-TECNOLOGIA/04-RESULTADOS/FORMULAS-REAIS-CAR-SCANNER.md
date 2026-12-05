# Formulas lidas no codigo do Car Scanner (classes PID_*, CarScannerMaui.dll) — constantes exatas
| Sensor | Formula (do codigo) |
|---|---|
| 231 Consumo instantaneo (l/100km) | FuelRate(l/h) * 100 / VSS(km/h), valido se VSS > 1e-5 e finito |
| 238 Potencia (kW) | FuelRate(l/h) * densidade(0,73 kg/L gasolina; 0,832 diesel) * 1000 / 60 / 60 * PCI(43,0 MJ/kg gasolina; 42,7 diesel) * 0,33 |
| 240 Torque (N.m) | POWER * 0,73549875 / 1,35962 / (6,28318 * RPM / 60) * 1000 |
| 237 Boost | MAP - barometrica (GetBoostFromMAP); caminho alternativo por MAF: ar = carga_abs/100 * densidade_ar(1,184 kg/m3 padrao) * cilindrada/cilindros * cilindros/2 * RPM/60 |
Fonte: extracao do IL das classes PID_InstantFuelConsumption, PID_PowerFromFuelConsumption, PID_TorqueFromPower_Fuel, PID_CalculatedBoost.
