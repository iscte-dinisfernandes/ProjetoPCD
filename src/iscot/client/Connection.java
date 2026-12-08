package iscot.client;

import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.net.InetAddress;
import java.net.Socket;

import iscot.enums.Areas;
import iscot.enums.Type;
import iscot.events.Event;
import iscot.events.RegistrationEvent;
import iscot.events.RegistrationResponse;

/**
 * Ligação do cliente ao servidor, usada por sensores, decisores e atuadores.
 * - Abre um Socket para o servidor e cria os canais de objetos;
 * - Faz o registo inicial (envia RegistrationEvent e recebe o ID atribuído);
 * - Se houver listener (decisores e atuadores), lança uma thread que fica a
 *   ler os eventos que chegam do servidor.
 */
public class Connection {

	private final String host;
	private final int port;
	private final Type clientType;
	private final Areas area;
	private final EventListener listener;

	private Socket socket;
	private ObjectOutputStream out;
	private ObjectInputStream in;
	private String assignedDeviceId;
	private volatile boolean running = false;
	private Thread listenerThread;

	public Connection(String host, int port, Type clientType, Areas area, EventListener listener) {
		this.host = host;
		this.port = port;
		this.clientType = clientType;
		this.area = area;
		this.listener = listener;
	}

	/**
	 * Estabelece a ligação ao servidor, inicializa os canais de objetos
	 * e efetua o registo inicial do cliente.
	 */
	public synchronized void start() throws IOException, ClassNotFoundException {
		try {
			InetAddress address = InetAddress.getByName(host);
			socket = new Socket(address, port);

			// Criar os canais pela ordem inversa à do servidor, senão ficam os dois bloqueados:
			// servidor cria out (com flush) -> in; cliente cria in -> out (com flush)
			in = new ObjectInputStream(socket.getInputStream());
			out = new ObjectOutputStream(socket.getOutputStream());
			out.flush();

			// Enviar pedido de registo inicial (Requisito 2.1)
			RegistrationEvent reg = new RegistrationEvent(clientType, area);
			out.writeObject(reg);
			out.flush();

			// Ler resposta de registo do servidor
			Object respObj = in.readObject();
			if (respObj instanceof RegistrationResponse) {
				RegistrationResponse resp = (RegistrationResponse) respObj;
				if (resp.isSuccess()) {
					this.assignedDeviceId = resp.getDeviceId();
					System.out.println("[Connection] Registado com sucesso no servidor! ID: " + assignedDeviceId);
				} else {
					throw new IOException("Registo recusado pelo servidor: " + resp.getMessage());
				}
			} else {
				throw new IOException("Resposta inesperada do servidor: " + respObj);
			}

			running = true;

			// Se tiver listener registado (Decisores e Atuadores), inicia uma thread para ler do socket
			if (listener != null) {
				listenerThread = new Thread("ClientListener-" + assignedDeviceId) {
					@Override
					public void run() {
						listenLoop();
					}
				};
				listenerThread.start();
			}
		} catch (IOException | ClassNotFoundException e) {
			close();
			throw e;
		}
	}

	/**
	 * Ciclo de escuta de eventos vindos do servidor.
	 */
	private void listenLoop() {
		try {
			while (running) {
				Object obj = in.readObject();
				if (obj instanceof Event && listener != null) {
					listener.onEventReceived((Event) obj);
				}
			}
		} catch (IOException | ClassNotFoundException e) {
			if (running) {
				System.err.println("[Connection] Ligação terminada: " + e.getMessage());
			}
		} finally {
			close();
		}
	}

	/**
	 * Envia um evento ao servidor de forma sincronizada.
	 */
	public synchronized void sendEvent(Event event) throws IOException {
		if (out == null || socket == null || socket.isClosed()) {
			throw new IOException("Não conectado ao servidor.");
		}
		// reset() para o stream não reenviar uma cópia antiga (em cache) do objeto
		out.reset();
		out.writeObject(event);
		out.flush();
	}

	public String getAssignedDeviceId() {
		return assignedDeviceId;
	}

	public Areas getArea() {
		return area;
	}

	public Type getClientType() {
		return clientType;
	}

	public synchronized void close() {
		running = false;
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
