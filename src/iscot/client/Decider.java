package iscot.client;

import java.io.IOException;

import iscot.enums.AirConditioningMode;
import iscot.enums.Areas;
import iscot.enums.Type;
import iscot.events.AreaIrrigationOrderEvent;
import iscot.events.AreaLightingOrderEvent;
import iscot.events.AreaTemperatureOrderEvent;
import iscot.events.AreaVentilationOrderEvent;
import iscot.events.Event;
import iscot.events.GroundMoistureSensorEvent;
import iscot.events.HighLevelOrderEvent;
import iscot.events.HumiditySensorEvent;
import iscot.events.LightSensorEvent;
import iscot.events.TemperatureSensorEvent;

/**
 * Cliente Decisor completo para uma área da casa (Secção 1.2 do enunciado).
 *
 * Responsabilidade:
 * - Liga-se ao servidor como DECIDER para uma determinada área;
 * - Consome leituras de todos os tipos de SensorEvent:
 *   - LightSensorEvent (< 50% -> ligar luzes)
 *   - HumiditySensorEvent (> 65% -> ligar ventilação)
 *   - GroundMoistureSensorEvent (< 35% -> ligar irrigação)
 *   - TemperatureSensorEvent (< 18°C -> Aquecimento; > 25°C -> Frio; caso contrário -> Desligado)
 * - Publica a ordem HighLevelOrderEvent correspondente no servidor.
 */
public class Decider {

	private static final double LIGHT_THRESHOLD = 50.0;
	private static final double HUMIDITY_THRESHOLD = 65.0;
	private static final double GROUND_MOISTURE_THRESHOLD = 35.0;
	private static final double TEMP_MIN = 18.0;
	private static final double TEMP_MAX = 25.0;

	private final String host;
	private final int port;
	private final Areas area;
	private Connection connection;

	public Decider(String host, int port, Areas area) {
		this.host = host;
		this.port = port;
		this.area = area;
	}

	public void start() throws IOException, ClassNotFoundException {
		this.connection = new Connection(host, port, Type.DECIDER, area, this::processIncomingEvent);
		connection.start();
		System.out.println("[Decisor @" + area + "] Ligado ao servidor e pronto a processar regras.");
	}

	/**
	 * Avalia a leitura do sensor e emite a ordem de alto nível adequada.
	 */
	private void processIncomingEvent(Event event) {
		System.out.println("[Decisor @" + area + "] Recebeu leitura: " + event);
		String deviceId = connection.getAssignedDeviceId();
		HighLevelOrderEvent order = null;

		if (event instanceof LightSensorEvent) {
			LightSensorEvent lse = (LightSensorEvent) event;
			boolean shouldTurnOn = lse.getValue() < LIGHT_THRESHOLD;
			order = new AreaLightingOrderEvent(deviceId, area, shouldTurnOn);
		} else if (event instanceof HumiditySensorEvent) {
			HumiditySensorEvent hse = (HumiditySensorEvent) event;
			boolean shouldTurnOn = hse.getValue() > HUMIDITY_THRESHOLD;
			order = new AreaVentilationOrderEvent(deviceId, area, shouldTurnOn);
		} else if (event instanceof GroundMoistureSensorEvent) {
			GroundMoistureSensorEvent gme = (GroundMoistureSensorEvent) event;
			boolean shouldTurnOn = gme.getValue() < GROUND_MOISTURE_THRESHOLD;
			order = new AreaIrrigationOrderEvent(deviceId, area, shouldTurnOn);
		} else if (event instanceof TemperatureSensorEvent) {
			TemperatureSensorEvent tse = (TemperatureSensorEvent) event;
			double temp = tse.getValue();
			AirConditioningMode mode;
			if (temp < TEMP_MIN) {
				mode = AirConditioningMode.Aquecimento;
			} else if (temp > TEMP_MAX) {
				mode = AirConditioningMode.Frio;
			} else {
				mode = AirConditioningMode.Desligado;
			}
			order = new AreaTemperatureOrderEvent(deviceId, area, mode);
		}

		if (order != null) {
			try {
				connection.sendEvent(order);
				System.out.println("[Decisor @" + area + "] Ordem enviada para o servidor: " + order);
			} catch (IOException e) {
				System.err.println("[Decisor @" + area + "] Erro ao enviar ordem: " + e.getMessage());
			}
		}
	}

	public void stop() {
		if (connection != null) {
			connection.close();
		}
	}

	public static void main(String[] args) {
		String host = "localhost";
		int port = 8080;
		Areas area = Areas.LivingRoom;

		if (args.length >= 3) {
			host = args[0];
			port = Integer.parseInt(args[1]);
			area = Areas.valueOf(args[2]);
		} else if (args.length >= 1) {
			area = Areas.valueOf(args[0]);
		}

		try {
			Decider decider = new Decider(host, port, area);
			decider.start();
		} catch (Exception e) {
			System.err.println("Erro no Decisor: " + e.getMessage());
		}
	}
}
