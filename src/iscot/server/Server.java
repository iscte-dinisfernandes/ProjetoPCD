package iscot.server;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import iscot.enums.Areas;
import iscot.enums.Type;
import iscot.events.Event;
import iscot.events.HighLevelOrderEvent;
import iscot.events.SensorEvent;

/**
 * Servidor central IscoT (Message Broker).
 *
 * Implementa:
 * - ServerSocket com uma thread dedicada (ClientHandler) por cliente (Requisito 1.1);
 * - Filas de eventos por (tópico, área) em Topics;
 * - Dispatchers por (tópico, área) que disponibilizam o evento à cabeça da fila e só
 *   avançam para o próximo evento quando todos os clientes interessados consultam o evento
 *   ou após um tempo máximo de espera (ModifiedCountdownLatch - Requisito 2.2 / Fase 7).
 */
public class Server {

	public static final int DEFAULT_PORT = 8080;
	public static final int DEFAULT_WAIT_PERIOD_MS = 3000;

	private final int port;
	private final int waitPeriodMs;
	private final List<ClientHandler> clients = new ArrayList<>();
	private final Topics topics = new Topics();
	private final Map<String, TopicSlot> topicSlots = new HashMap<>();
	private final List<Thread> dispatcherThreads = new ArrayList<>();

	private int idCounter = 1;
	private volatile boolean running = true;
	private ServerSocket serverSocket;

	/** Evento a entregar a um cliente + latch onde o cliente regista o consumo. */
	static class DeliveryTask {
		final Event event;
		final ModifiedCountdownLatch latch;

		DeliveryTask(Event event, ModifiedCountdownLatch latch) {
			this.event = event;
			this.latch = latch;
		}
	}

	/**
	 * Evento atualmente disponível num (tópico, área).
	 * pendingDeviceIds = clientes que ainda não foram buscar o evento; quando um
	 * cliente o vai buscar sai do conjunto, por isso nunca o recebe duas vezes.
	 */
	private static class TopicSlot {
		Event currentEvent;
		ModifiedCountdownLatch latch;
		Set<String> pendingDeviceIds;
	}

	public Server(int port) {
		this(port, DEFAULT_WAIT_PERIOD_MS);
	}

	public Server(int port, int waitPeriodMs) {
		this.port = port;
		this.waitPeriodMs = waitPeriodMs;
		Type[] managedTopics = { Type.SENSOR, Type.DECIDER };
		for (Type topic : managedTopics) {
			for (Areas area : Areas.values()) {
				topicSlots.put(slotKey(topic, area), new TopicSlot());
			}
		}
	}

	public void start() throws IOException {
		serverSocket = new ServerSocket(port);
		startDispatchers();
		System.out.println("==================================================");
		System.out.println("   Servidor IscoT iniciado no porto " + port);
		System.out.println("==================================================");

		try {
			while (running) {
				Socket clientSocket = serverSocket.accept();
				System.out.println("[Server] Nova ligação recebida de " + clientSocket.getRemoteSocketAddress());
				ClientHandler handler = new ClientHandler(clientSocket, this);
				handler.start();
			}
		} catch (IOException e) {
			if (running) {
				System.err.println("[Server] Erro no ServerSocket: " + e.getMessage());
			}
		} finally {
			stop();
		}
	}

	private void startDispatchers() {
		Type[] managedTopics = { Type.SENSOR, Type.DECIDER };
		for (Type topic : managedTopics) {
			for (Areas area : Areas.values()) {
				Thread dispatcher = new Thread(() -> dispatchLoop(topic, area),
						"Dispatcher-" + topic + "-" + area);
				dispatcher.setDaemon(true);
				dispatcherThreads.add(dispatcher);
				dispatcher.start();
			}
		}
	}

	private void dispatchLoop(Type topic, Areas area) {
		Type subscriberType = (topic == Type.SENSOR) ? Type.DECIDER : Type.ACTUATOR;
		TopicSlot slot = topicSlots.get(slotKey(topic, area));

		while (running) {
			try {
				Event head = topics.peekHeadBlocking(topic, area);
				List<ClientHandler> targets = getSubscribers(subscriberType, area);

				if (targets.isEmpty()) {
					topics.removeHead(topic, area);
					continue;
				}

				Set<String> pendingIds = new HashSet<>();
				for (ClientHandler target : targets) {
					pendingIds.add(target.getDeviceId());
				}
				ModifiedCountdownLatch latch = new ModifiedCountdownLatch(pendingIds.size());

				// Disponibiliza o evento à cabeça da fila e acorda os clientes subscritos
				synchronized (slot) {
					slot.currentEvent = head;
					slot.latch = latch;
					slot.pendingDeviceIds = pendingIds;
					slot.notifyAll();
				}

				// Espera que todos os clientes consultem o evento ou que expire waitPeriod
				latch.await(waitPeriodMs);

				synchronized (slot) {
					slot.currentEvent = null;
					slot.latch = null;
					slot.pendingDeviceIds = null;
				}

				int remaining = latch.getCount();
				if (remaining == 0) {
					System.out.println("[Server @" + topic + "/" + area + "] Evento consultado por todos os clientes: " + head);
				} else {
					System.out.println("[Server @" + topic + "/" + area + "] Timeout (" + waitPeriodMs
							+ " ms) à espera de " + remaining + " cliente(s) para: " + head);
				}

				topics.removeHead(topic, area);
			} catch (InterruptedException e) {
				if (!running) {
					break;
				}
			}
		}
	}

	/**
	 * Usado pela thread de entrega de cada ClientHandler consumidor para esperar
	 * pelo próximo evento disponível no seu tópico e área.
	 */
	DeliveryTask awaitNextEvent(ClientHandler handler) throws InterruptedException {
		Type consumedTopic = consumedTopicFor(handler.getClientType());
		if (consumedTopic == null || handler.getArea() == null) {
			return null;
		}
		TopicSlot slot = topicSlots.get(slotKey(consumedTopic, handler.getArea()));
		synchronized (slot) {
			// Espera até haver um evento que este cliente ainda não foi buscar
			while (running && handler.isRunning()
					&& (slot.pendingDeviceIds == null
						|| !slot.pendingDeviceIds.contains(handler.getDeviceId()))) {
				slot.wait();
			}
			if (!running || !handler.isRunning()) {
				return null;
			}
			slot.pendingDeviceIds.remove(handler.getDeviceId());
			return new DeliveryTask(slot.currentEvent, slot.latch);
		}
	}

	private String slotKey(Type topic, Areas area) {
		return topic.name() + ":" + area.name();
	}

	private synchronized List<ClientHandler> getSubscribers(Type subscriberType, Areas area) {
		List<ClientHandler> targets = new ArrayList<>();
		for (ClientHandler client : clients) {
			if (client.getClientType() == subscriberType && client.getArea() == area) {
				targets.add(client);
			}
		}
		return targets;
	}

	/** Gera um identificador único no sistema (Requisito 2.1). */
	public synchronized String generateDeviceId(Type clientType) {
		return "dev-" + clientType.name().toLowerCase() + "-" + (idCounter++);
	}

	/** Regista um cliente já validado e pronto a receber eventos. */
	public synchronized void registerClient(ClientHandler handler) {
		clients.add(handler);
	}

	/** Remove um cliente quando se desliga e liberta eventuais latches em espera por ele. */
	public void unregisterClient(ClientHandler handler) {
		int activeCount;
		synchronized (this) {
			clients.remove(handler);
			activeCount = clients.size();
		}
		releasePendingForClient(handler);
		System.out.println("[Server] Cliente removido: " + handler.getDeviceId() + " (Total ativos: " + activeCount + ")");
	}

	private void releasePendingForClient(ClientHandler handler) {
		if (handler.getClientType() == null || handler.getArea() == null || handler.getDeviceId() == null) {
			return;
		}
		Type consumedTopic = consumedTopicFor(handler.getClientType());
		if (consumedTopic == null) {
			return;
		}
		TopicSlot slot = topicSlots.get(slotKey(consumedTopic, handler.getArea()));
		synchronized (slot) {
			if (slot.pendingDeviceIds != null && slot.pendingDeviceIds.remove(handler.getDeviceId()) && slot.latch != null) {
				slot.latch.countdown();
			}
			slot.notifyAll();
		}
	}

	private Type consumedTopicFor(Type clientType) {
		if (clientType == Type.DECIDER) {
			return Type.SENSOR;
		}
		if (clientType == Type.ACTUATOR) {
			return Type.DECIDER;
		}
		return null;
	}

	/**
	 * Publica o evento recebido na fila do tópico/área respetivos.
	 * Cada cliente só pode publicar no seu tópico (secção 1 do enunciado):
	 * sensores publicam SensorEvent, decisores publicam HighLevelOrderEvent
	 * e atuadores não publicam nada. O evento tem de ser da área do cliente.
	 */
	public void onEventReceived(ClientHandler sender, Event event) {
		boolean podePublicar =
				(sender.getClientType() == Type.SENSOR && event instanceof SensorEvent)
				|| (sender.getClientType() == Type.DECIDER && event instanceof HighLevelOrderEvent);

		if (!podePublicar || event.getArea() != sender.getArea()) {
			System.out.println("[Server] Evento ignorado: " + sender.getDeviceId() + " ("
					+ sender.getClientType() + " em " + sender.getArea() + ") não pode publicar " + event);
			return;
		}
		topics.publish(event);
	}

	public void stop() {
		List<ClientHandler> snapshot;
		List<Thread> dispatchersSnapshot;
		boolean wasRunning;
		synchronized (this) {
			wasRunning = running;
			running = false;
			snapshot = new ArrayList<>(clients);
			clients.clear();
			dispatchersSnapshot = new ArrayList<>(dispatcherThreads);
			dispatcherThreads.clear();
		}

		for (Thread t : dispatchersSnapshot) {
			t.interrupt();
		}

		for (TopicSlot slot : topicSlots.values()) {
			synchronized (slot) {
				slot.notifyAll();
			}
		}

		try {
			if (serverSocket != null && !serverSocket.isClosed()) {
				serverSocket.close();
			}
		} catch (IOException ignored) {}

		for (ClientHandler client : snapshot) {
			client.close();
		}
		if (wasRunning) {
			System.out.println("[Server] Servidor IscoT encerrado.");
		}
	}

	public static void main(String[] args) {
		int port = DEFAULT_PORT;
		if (args.length >= 1) {
			try {
				port = Integer.parseInt(args[0]);
			} catch (NumberFormatException e) {
				System.err.println("Porto inválido, a usar " + DEFAULT_PORT);
			}
		}

		Server server = new Server(port);
		try {
			server.start();
		} catch (IOException e) {
			System.err.println("Erro ao iniciar o servidor: " + e.getMessage());
		}
	}
}
