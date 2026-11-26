package iscot.server;

import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.net.Socket;

import iscot.enums.Areas;
import iscot.enums.Type;
import iscot.events.Event;
import iscot.events.RegistrationEvent;
import iscot.events.RegistrationResponse;

/**
 * Thread dedicada a gerir a ligação com um cliente remoto (Requisito 1.1).
 * Responsável por:
 * - Realizar o aperto de mão inicial e validação de tipo/área;
 * - Receber eventos enviados pelo cliente e publicá-los no Server;
 * - Para clientes consumidores (DECIDER/ACTUATOR), consultar eventos disponibilizados
 *   no tópico respetivo, enviá-los ao cliente e registar o consumo no ModifiedCountdownLatch.
 */
public class ClientHandler extends Thread {

	private final Socket socket;
	private final Server server;

	private ObjectOutputStream out;
	private ObjectInputStream in;

	private String deviceId;
	private Type clientType;
	private Areas area;
	private volatile boolean running = true;
	private Thread deliveryThread;

	public ClientHandler(Socket socket, Server server) {
		this.socket = socket;
		this.server = server;
	}

	@Override
	public void run() {
		boolean registered = false;
		try {
			// Nos slides: abrir canais de objetos (out primeiro no servidor, seguido de flush)
			out = new ObjectOutputStream(socket.getOutputStream());
			out.flush();
			in = new ObjectInputStream(socket.getInputStream());

			// 1. Receber registo inicial
			Object firstObj = in.readObject();
			if (!(firstObj instanceof RegistrationEvent)) {
				sendReject("Primeiro evento tem de ser RegistrationEvent");
				return;
			}

			RegistrationEvent reg = (RegistrationEvent) firstObj;
			this.clientType = reg.getType();
			this.area = reg.getArea();

			// Validar se o tipo e a área são válidos (Requisito 2.1)
			if (clientType == null || clientType == Type.DWC || area == null) {
				sendReject("Tipo de dispositivo ou área inválidos: tipo=" + clientType + ", área=" + area);
				return;
			}

			// Gerar ID único e enviar confirmação de registo antes de ativar envio de eventos
			this.deviceId = server.generateDeviceId(clientType);
			RegistrationResponse okResp = new RegistrationResponse(deviceId, area, true, "Registado com sucesso");
			out.writeObject(okResp);
			out.flush();

			server.registerClient(this);
			registered = true;

			if (clientType == Type.DECIDER || clientType == Type.ACTUATOR) {
				startDeliveryThread();
			}

			System.out.println("[ClientHandler] Cliente registado com sucesso: ID=" + deviceId
					+ " (" + clientType + " em " + area + ")");

			// 2. Ciclo de leitura de eventos do cliente
			while (running) {
				Object obj = in.readObject();
				if (obj instanceof Event) {
					Event event = (Event) obj;
					System.out.println("[ClientHandler @" + deviceId + "] Evento recebido do cliente: " + event);
					server.onEventReceived(this, event);
				}
			}

		} catch (IOException | ClassNotFoundException e) {
			System.out.println("[ClientHandler] Cliente " + (deviceId != null ? deviceId : "não-registado") + " desligou-se.");
		} finally {
			close();
			if (registered) {
				server.unregisterClient(this);
			}
		}
	}

	private void startDeliveryThread() {
		deliveryThread = new Thread(() -> {
			long lastSeq = 0;
			try {
				while (running) {
					Server.DeliveryTask task = server.awaitNextEvent(this, lastSeq);
					if (task == null) {
						break;
					}
					lastSeq = task.seq;
					try {
						sendEvent(task.event);
					} finally {
						task.latch.countdown();
					}
				}
			} catch (InterruptedException ignored) {}
		}, "Delivery-" + deviceId);
		deliveryThread.setDaemon(true);
		deliveryThread.start();
	}

	/**
	 * Envia um evento a este cliente de forma sincronizada.
	 */
	public synchronized void sendEvent(Event event) {
		if (!running || out == null) return;
		try {
			out.reset();
			out.writeObject(event);
			out.flush();
		} catch (IOException e) {
			System.err.println("[ClientHandler] Erro ao enviar evento para " + deviceId + ": " + e.getMessage());
			close();
		}
	}

	private void sendReject(String reason) {
		try {
			System.err.println("[ClientHandler] Recusando ligação: " + reason);
			RegistrationResponse failResp = new RegistrationResponse(null, area, false, reason);
			out.writeObject(failResp);
			out.flush();
		} catch (IOException ignored) {}
		close();
	}

	public boolean isRunning() {
		return running;
	}

	public String getDeviceId() {
		return deviceId;
	}

	public Type getClientType() {
		return clientType;
	}

	public Areas getArea() {
		return area;
	}

	public synchronized void close() {
		running = false;
		if (deliveryThread != null) {
			deliveryThread.interrupt();
		}
		try {
			if (in != null) in.close();
		} catch (IOException ignored) {}
		try {
			if (out != null) out.close();
		} catch (IOException ignored) {}
		try {
			if (socket != null && !socket.isClosed()) socket.close();
		} catch (IOException ignored) {}
	}
}
