package iscot.server;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import iscot.enums.Areas;
import iscot.enums.Type;
import iscot.events.Event;
import iscot.events.HighLevelOrderEvent;
import iscot.events.SensorEvent;

/**
 * Estrutura de tópicos com filas bloqueantes produtor-consumidor por (tópico, área).
 *
 * Há dois tópicos:
 *  - SENSOR:  leituras dos sensores (quem as lê são os decisores);
 *  - DECIDER: ordens de alto nível dos decisores (quem as lê são os atuadores).
 *
 * Coordenação implementada de raiz com synchronized/wait/notifyAll sobre a fila
 * de cada (tópico, área), conforme os mandamentos de PCD.
 */
public class Topics {

	private final Map<Areas, List<Event>> sensorTopic = new HashMap<>();
	private final Map<Areas, List<Event>> deciderTopic = new HashMap<>();

	public Topics() {
		for (Areas area : Areas.values()) {
			sensorTopic.put(area, new ArrayList<>());
			deciderTopic.put(area, new ArrayList<>());
		}
	}

	private List<Event> getQueue(Type topic, Areas area) {
		if (topic == Type.SENSOR) {
			return sensorTopic.get(area);
		}
		if (topic == Type.DECIDER) {
			return deciderTopic.get(area);
		}
		throw new IllegalArgumentException("Tópico inválido: " + topic);
	}

	/** Coloca o evento no fim da fila do seu tópico e área e notifica consumidores. */
	public void publish(Event event) {
		Type topic;
		if (event instanceof SensorEvent) {
			topic = Type.SENSOR;
		} else if (event instanceof HighLevelOrderEvent) {
			topic = Type.DECIDER;
		} else {
			System.out.println("Evento sem tópico, ignorado: " + event);
			return;
		}

		List<Event> queue = getQueue(topic, event.getArea());
		synchronized (queue) {
			queue.add(event);
			queue.notifyAll();
		}
	}

	/** Devolve uma cópia dos eventos atuais de um tópico numa área. */
	public List<Event> getEvents(Type topic, Areas area) {
		List<Event> queue = getQueue(topic, area);
		synchronized (queue) {
			return new ArrayList<>(queue);
		}
	}

	/**
	 * Bloqueia até haver pelo menos um evento na fila e devolve a cabeça da fila
	 * SEM a remover (só será removida após consumo/timeout na Fase 7).
	 */
	public Event peekHeadBlocking(Type topic, Areas area) throws InterruptedException {
		List<Event> queue = getQueue(topic, area);
		synchronized (queue) {
			while (queue.isEmpty()) {
				queue.wait();
			}
			return queue.get(0);
		}
	}

	/** Remove e devolve o evento à cabeça da fila (quando considerado consumido). */
	public Event removeHead(Type topic, Areas area) {
		List<Event> queue = getQueue(topic, area);
		synchronized (queue) {
			if (queue.isEmpty()) {
				return null;
			}
			return queue.remove(0);
		}
	}
}
