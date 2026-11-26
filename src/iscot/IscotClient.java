package iscot;

import iscot.client.ACActuator;
import iscot.client.Decider;
import iscot.client.GroundMoistureSensor;
import iscot.client.HumiditySensor;
import iscot.client.IrrigationActuator;
import iscot.client.LightActuator;
import iscot.client.LightSensor;
import iscot.client.TemperatureSensor;
import iscot.client.Ventilator;
import iscot.enums.Areas;

/**
 * Ponto de entrada unificado para lançar clientes IscoT via linha de comandos (Requisito 2.1):
 * java iscot.IscotClient <IP> <PORT> <AreaDispositivo> <TipoDispositivo>
 */
public class IscotClient {

	public static Areas parseArea(String raw) {
		for (Areas a : Areas.values()) {
			if (a.name().equalsIgnoreCase(raw.trim())) {
				return a;
			}
		}
		throw new IllegalArgumentException("Área desconhecida: " + raw);
	}

	public static void main(String[] args) {
		if (args.length < 4) {
			System.err.println("Uso: java iscot.IscotClient <IP> <PORT> <Area> <TipoDispositivo>");
			System.err.println("Áreas: LivingRoom, BedRoom, Kitchen, WC, Garden");
			System.err.println("Tipos: Decider, LightSensor, HumiditySensor, TemperatureSensor, GroundMoistureSensor, "
					+ "LightActuator, ACActuator, Ventilator, IrrigationActuator");
			System.exit(1);
		}

		String ip = args[0];
		String port = args[1];
		Areas area = parseArea(args[2]);
		String tipo = args[3].trim().toLowerCase();
		String[] forwardArgs = { ip, port, area.name() };

		switch (tipo) {
			case "decider":
				Decider.main(forwardArgs);
				break;
			case "lightsensor":
			case "light_sensor":
				LightSensor.main(forwardArgs);
				break;
			case "humiditysensor":
			case "humidity_sensor":
				HumiditySensor.main(forwardArgs);
				break;
			case "temperaturesensor":
			case "temperature_sensor":
				TemperatureSensor.main(forwardArgs);
				break;
			case "groundmoisturesensor":
			case "ground_moisture_sensor":
				GroundMoistureSensor.main(forwardArgs);
				break;
			case "lightactuator":
			case "light_actuator":
				LightActuator.main(forwardArgs);
				break;
			case "acactuator":
			case "ac_actuator":
				ACActuator.main(forwardArgs);
				break;
			case "ventilator":
				Ventilator.main(forwardArgs);
				break;
			case "irrigationactuator":
			case "irrigation_actuator":
				IrrigationActuator.main(forwardArgs);
				break;
			default:
				System.err.println("Tipo de dispositivo desconhecido: " + args[3]);
				System.exit(1);
		}
	}
}
