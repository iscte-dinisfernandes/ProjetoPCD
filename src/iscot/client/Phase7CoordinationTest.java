package iscot.client;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import iscot.enums.AirConditioningMode;
import iscot.enums.Areas;
import iscot.enums.Type;
import iscot.events.AreaIrrigationOrderEvent;
import iscot.events.AreaLightingOrderEvent;
import iscot.events.AreaTemperatureOrderEvent;
import iscot.events.AreaVentilationOrderEvent;
import iscot.events.Event;
import iscot.events.GroundMoistureSensorEvent;
import iscot.events.HumiditySensorEvent;
import iscot.events.LightSensorEvent;
import iscot.events.TemperatureSensorEvent;
import iscot.server.ModifiedCountdownLatch;
import iscot.server.Server;

/**
 * Bateria de testes headless para validar as Fases 5 a 7 (sem o Extra da secção 2.3):
 * 1. ModifiedCountdownLatch (countdown antecipado e timeout);
 * 2. Recusa de registo inválido (Type.DWC / null);
 * 3. Fila ordenada com 2 atuadores, Decider e 4 tipos de sensores;
 * 4. Isolamento entre áreas (LivingRoom vs Garden);
 * 5. Cada cliente só pode publicar no seu tópico.
 */
public class Phase7CoordinationTest {

	private static void assertTrue(boolean cond, String msg) {
		if (!cond) {
			throw new AssertionError("FALHA NO TESTE: " + msg);
		}
	}

	private static void testModifiedCountdownLatch() throws InterruptedException {
		System.out.println("--- Teste 1: ModifiedCountdownLatch ---");
		ModifiedCountdownLatch latch1 = new ModifiedCountdownLatch(2);
		new Thread(() -> {
			try {
				Thread.sleep(80);
				latch1.countdown();
				Thread.sleep(80);
				latch1.countdown();
			} catch (InterruptedException ignored) {}
		}).start();

		long t0 = System.currentTimeMillis();
		latch1.await(2000);
		long elapsed1 = System.currentTimeMillis() - t0;
		assertTrue(latch1.getCount() == 0, "Count devia ser 0 após 2 countdowns");
		assertTrue(elapsed1 < 1000, "Latch devia libertar logo após countdowns (demorou " + elapsed1 + "ms)");

		ModifiedCountdownLatch latch2 = new ModifiedCountdownLatch(2);
		latch2.countdown();
		long t1 = System.currentTimeMillis();
		latch2.await(250);
		long elapsed2 = System.currentTimeMillis() - t1;
		assertTrue(latch2.getCount() == 1, "Count devia continuar a 1 após timeout");
		assertTrue(elapsed2 >= 200, "Latch devia esperar pelo menos ~250ms no timeout");
		System.out.println("OK Teste 1!");
	}

	private static void testInvalidRegistrationRejected() throws Exception {
		System.out.println("--- Teste 2: Recusa de tipo inválido (DWC / null) ---");
		int port = 8091;
		Server server = new Server(port, 500);
		new Thread(() -> {
			try {
				server.start();
			} catch (IOException ignored) {}
		}).start();
		Thread.sleep(300);

		boolean rejectedDwc = false;
		try {
			Connection bad = new Connection("localhost", port, Type.DWC, Areas.LivingRoom, null);
			bad.start();
		} catch (IOException e) {
			rejectedDwc = true;
		}
		assertTrue(rejectedDwc, "Tipo DWC devia ser recusado pelo servidor");

		boolean rejectedNullArea = false;
		try {
			Connection bad = new Connection("localhost", port, Type.SENSOR, null, null);
			bad.start();
		} catch (IOException e) {
			rejectedNullArea = true;
		}
		assertTrue(rejectedNullArea, "Área null devia ser recusada pelo servidor");

		server.stop();
		Thread.sleep(200);
		System.out.println("OK Teste 2!");
	}

	private static void testEndToEndAllRulesAndMultipleActuators() throws Exception {
		System.out.println("--- Teste 3: Fluxo completo com Decider + 2 Atuadores + 4 Sensores ---");
		int port = 8092;
		Server server = new Server(port, 1000);
		new Thread(() -> {
			try {
				server.start();
			} catch (IOException ignored) {}
		}).start();
		Thread.sleep(300);

		List<Event> actuator1Events = Collections.synchronizedList(new ArrayList<>());
		List<Event> actuator2Events = Collections.synchronizedList(new ArrayList<>());
		List<Event> gardenActuatorEvents = Collections.synchronizedList(new ArrayList<>());

		Connection act1 = new Connection("localhost", port, Type.ACTUATOR, Areas.LivingRoom, actuator1Events::add);
		Connection act2 = new Connection("localhost", port, Type.ACTUATOR, Areas.LivingRoom, actuator2Events::add);
		Connection gardenAct = new Connection("localhost", port, Type.ACTUATOR, Areas.Garden, gardenActuatorEvents::add);
		act1.start();
		act2.start();
		gardenAct.start();

		Decider decider = new Decider("localhost", port, Areas.LivingRoom);
		decider.start();

		Connection sensor = new Connection("localhost", port, Type.SENSOR, Areas.LivingRoom, null);
		sensor.start();
		Thread.sleep(200);

		String sId = sensor.getAssignedDeviceId();
		sensor.sendEvent(new LightSensorEvent(sId, Areas.LivingRoom, 15.0));
		sensor.sendEvent(new HumiditySensorEvent(sId, Areas.LivingRoom, 80.0));
		sensor.sendEvent(new GroundMoistureSensorEvent(sId, Areas.LivingRoom, 10.0));
		sensor.sendEvent(new TemperatureSensorEvent(sId, Areas.LivingRoom, 30.0));

		long deadline = System.currentTimeMillis() + 4000;
		while (System.currentTimeMillis() < deadline && (actuator1Events.size() < 4 || actuator2Events.size() < 4)) {
			Thread.sleep(50);
		}

		assertTrue(actuator1Events.size() == 4, "Atuador 1 devia ter recebido 4 ordens, recebeu " + actuator1Events.size());
		assertTrue(actuator2Events.size() == 4, "Atuador 2 devia ter recebido 4 ordens, recebeu " + actuator2Events.size());
		assertTrue(gardenActuatorEvents.isEmpty(), "Atuador do Garden não devia receber eventos da LivingRoom");
		assertTrue(actuator1Events.get(0) instanceof AreaLightingOrderEvent && ((AreaLightingOrderEvent) actuator1Events.get(0)).isTurnOn(), "1a ordem devia ser ligar luz");
		assertTrue(actuator1Events.get(1) instanceof AreaVentilationOrderEvent && ((AreaVentilationOrderEvent) actuator1Events.get(1)).isTurnOn(), "2a ordem devia ser ligar ventilação");
		assertTrue(actuator1Events.get(2) instanceof AreaIrrigationOrderEvent && ((AreaIrrigationOrderEvent) actuator1Events.get(2)).isTurnOn(), "3a ordem devia ser ligar rega");
		assertTrue(actuator1Events.get(3) instanceof AreaTemperatureOrderEvent
				&& ((AreaTemperatureOrderEvent) actuator1Events.get(3)).getMode() == AirConditioningMode.Frio, "4a ordem devia ser AC Frio");

		sensor.close();
		decider.stop();
		act1.close();
		act2.close();
		gardenAct.close();
		server.stop();
		Thread.sleep(200);
		System.out.println("OK Teste 3!");
	}

	/** Um atuador não pode publicar leituras de sensor: o servidor deve ignorar o evento. */
	private static void testClientCanOnlyPublishOwnTopic() throws Exception {
		System.out.println("--- Teste 4: Cliente só publica no seu tópico ---");
		int port = 8093;
		Server server = new Server(port, 500);
		new Thread(() -> {
			try {
				server.start();
			} catch (IOException ignored) {}
		}).start();
		Thread.sleep(300);

		List<Event> deciderEvents = Collections.synchronizedList(new ArrayList<>());
		Connection decider = new Connection("localhost", port, Type.DECIDER, Areas.Kitchen, deciderEvents::add);
		Connection actuator = new Connection("localhost", port, Type.ACTUATOR, Areas.Kitchen, e -> {});
		decider.start();
		actuator.start();
		Thread.sleep(200);

		// Atuador tenta publicar uma leitura de sensor -> deve ser ignorada
		actuator.sendEvent(new LightSensorEvent(actuator.getAssignedDeviceId(), Areas.Kitchen, 10.0));
		Thread.sleep(500);
		assertTrue(deciderEvents.isEmpty(), "Decisor não devia receber eventos publicados por um atuador");

		decider.close();
		actuator.close();
		server.stop();
		Thread.sleep(200);
		System.out.println("OK Teste 4!");
	}

	public static void main(String[] args) throws Exception {
		testModifiedCountdownLatch();
		testInvalidRegistrationRejected();
		testEndToEndAllRulesAndMultipleActuators();
		testClientCanOnlyPublishOwnTopic();
		System.out.println("\n>>> TODOS OS TESTES DAS FASES 5-7 PASSARAM COM SUCESSO! <<<");
		System.exit(0);
	}
}
