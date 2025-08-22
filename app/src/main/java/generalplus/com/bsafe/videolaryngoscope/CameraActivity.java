package com.bsafe.videolaryngoscope;

import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.opengl.GLSurfaceView;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.util.Log;
import android.view.View;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.constraintlayout.widget.Group;
import androidx.core.content.FileProvider;

import com.generalplus.ffmpegLib.ffmpegWrapper;

import java.io.File;
import java.io.FileOutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.SocketTimeoutException;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.Locale;

public class CameraActivity extends AppCompatActivity {

    private static final String TAG = "CameraActivity";
    private static final String FILE_PROVIDER_AUTHORITY = "com.bsafe.videolaryngoscope.provider";

    // Configuração UDP correta baseada na captura do GoPlus
    private static final int DRONE_COMMAND_PORT = 20000; // Porta para enviar comandos
    private static final int LOCAL_VIDEO_PORT = 5000; // Porta inicial para tentar receber vídeo

    // UI Components
    private GLSurfaceView glSurfaceView;
    private ImageView jpegImageView;
    private ImageView flashImageView;
    private Group cameraControlsGroup;
    private Group permissionsGroup;
    private TextView statusTextView;
    private ImageButton buttonRecord;
    private ImageButton buttonPhoto;
    private LinearLayout shareLayout;

    // Conexão UDP
    private String droneIp = "192.168.100.1";
    private DatagramSocket commandSocket;
    private DatagramSocket videoSocket;
    private Thread commandThread;
    private Thread videoReceiveThread;
    private volatile boolean isRunning = false;
    private boolean isConnected = false;
    private boolean isRecording = false;
    private String lastMediaPath = null;
    private int frameCount = 0;

    // FFmpeg wrapper
    private ffmpegWrapper ffmpeg;

    private final Handler handler = new Handler(Looper.getMainLooper()) {
        @Override
        public void handleMessage(@NonNull Message msg) {
            switch (msg.what) {
                case 1: // Frame JPEG recebido
                    Bitmap bitmap = (Bitmap) msg.obj;
                    if (bitmap != null) {
                        displayFrame(bitmap);
                    }
                    break;

                case 2: // Conexão estabelecida
                    updateStatusText("Status: Conectado");
                    isConnected = true;
                    updateButtonStates();
                    break;

                case 3: // Erro
                    String error = (String) msg.obj;
                    updateStatusText("Erro: " + error);
                    break;

                case 4: // Foto salva
                    showFlashEffect();
                    Toast.makeText(CameraActivity.this, "Foto salva!", Toast.LENGTH_SHORT).show();
                    showShareOption();
                    break;
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.screen_camera);
        Log.d(TAG, "onCreate called");

        // Receber IP do Intent
        Intent intent = getIntent();
        String receivedIp = intent.getStringExtra("DEVICE_IP_ADDRESS");
        if (receivedIp != null && !receivedIp.isEmpty()) {
            this.droneIp = receivedIp;
            Log.d(TAG, "Device IP set to: " + droneIp);
        }

        initViews();
        setupGLSurfaceView();
    }

    @Override
    protected void onResume() {
        super.onResume();
        Log.d(TAG, "onResume called");

        if (glSurfaceView != null) {
            glSurfaceView.onResume();
        }

        // Iniciar conexão UDP após um pequeno delay
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                startUDPConnection();
            }
        }, 500);
    }

    @Override
    protected void onPause() {
        super.onPause();
        Log.d(TAG, "onPause called");

        if (glSurfaceView != null) {
            glSurfaceView.onPause();
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        Log.d(TAG, "onDestroy called");
        stopUDPConnection();
    }

    private void initViews() {
        glSurfaceView = findViewById(R.id.gl_surface_view);
        jpegImageView = findViewById(R.id.jpeg_image_view);
        flashImageView = findViewById(R.id.flash_image_view);
        cameraControlsGroup = findViewById(R.id.camera_controls_group);
        permissionsGroup = findViewById(R.id.permissions_group);
        statusTextView = findViewById(R.id.download_status_textview);
        buttonRecord = findViewById(R.id.button_record);
        buttonPhoto = findViewById(R.id.button_photo);
        shareLayout = findViewById(R.id.share_layout);

        // Configurar visibilidade inicial
        glSurfaceView.setVisibility(View.GONE);
        jpegImageView.setVisibility(View.VISIBLE);
        cameraControlsGroup.setVisibility(View.VISIBLE);
        permissionsGroup.setVisibility(View.GONE);

        // Configurar listeners
        findViewById(R.id.button_back).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });

        buttonRecord.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleRecording();
            }
        });

        buttonPhoto.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                capturePhoto();
            }
        });

        shareLayout.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                shareLastMedia();
            }
        });

        updateButtonStates();
    }

    private void setupGLSurfaceView() {
        try {
            Log.d(TAG, "Setting up GLSurfaceView");
            ffmpeg = new ffmpegWrapper();
            ffmpeg.SetViewHandler(handler);
            glSurfaceView.setEGLContextClientVersion(2);
            glSurfaceView.setRenderer(ffmpeg);
            glSurfaceView.setRenderMode(GLSurfaceView.RENDERMODE_WHEN_DIRTY);
            Log.d(TAG, "GLSurfaceView setup complete");
        } catch (Exception e) {
            Log.e(TAG, "Erro ao configurar GLSurfaceView: " + e.getMessage(), e);
        }
    }

    private void startUDPConnection() {
        updateStatusText("Status: Conectando UDP...");
        isRunning = true;

        // Thread para enviar comandos UDP
        commandThread = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    commandSocket = new DatagramSocket();
                    InetAddress droneAddress = InetAddress.getByName(droneIp);

                    // Enviar comando inicial (formato do GoPlus)
                    String initCommand = "?action=stream";
                    byte[] commandData = initCommand.getBytes();
                    DatagramPacket packet = new DatagramPacket(
                            commandData,
                            commandData.length,
                            droneAddress,
                            DRONE_COMMAND_PORT
                    );

                    Log.d(TAG, "Enviando comando inicial para " + droneIp + ":" + DRONE_COMMAND_PORT);
                    commandSocket.send(packet);

                    // Enviar heartbeat/keepalive periodicamente
                    while (isRunning) {
                        try {
                            Thread.sleep(3000); // A cada 3 segundos

                            // Enviar keepalive
                            String heartbeat = "keepalive";
                            byte[] hbData = heartbeat.getBytes();
                            DatagramPacket hbPacket = new DatagramPacket(
                                    hbData,
                                    hbData.length,
                                    droneAddress,
                                    DRONE_COMMAND_PORT
                            );
                            commandSocket.send(hbPacket);
                            Log.d(TAG, "Heartbeat enviado");

                        } catch (InterruptedException e) {
                            break;
                        } catch (Exception e) {
                            Log.e(TAG, "Erro no heartbeat: " + e.getMessage());
                        }
                    }
                } catch (Exception e) {
                    Log.e(TAG, "Erro no comando UDP: " + e.getMessage());
                    handler.obtainMessage(3, "Falha ao enviar comandos").sendToTarget();
                } finally {
                    if (commandSocket != null && !commandSocket.isClosed()) {
                        commandSocket.close();
                    }
                }
            }
        });
        commandThread.start();

        // Thread para receber stream de vídeo
        videoReceiveThread = new Thread(new Runnable() {
            @Override
            public void run() {
                // Tentar várias portas possíveis para receber vídeo
                int[] possiblePorts = {1234, 5000, 5001, 6666, 8080, 8888, 9999, 20001};

                for (int port : possiblePorts) {
                    if (!isRunning) break;

                    try {
                        Log.d(TAG, "Tentando receber vídeo na porta " + port);
                        DatagramSocket testSocket = new DatagramSocket(port);
                        testSocket.setSoTimeout(2000); // 2 segundos timeout

                        byte[] buffer = new byte[65535];
                        DatagramPacket packet = new DatagramPacket(buffer, buffer.length);

                        try {
                            testSocket.receive(packet);

                            // Recebeu dados! Esta é a porta correta
                            Log.d(TAG, "VÍDEO ENCONTRADO NA PORTA " + port + "!");
                            Log.d(TAG, "Primeiro pacote: " + packet.getLength() + " bytes de " + packet.getAddress());

                            videoSocket = testSocket;
                            videoSocket.setSoTimeout(5000); // Aumentar timeout para operação normal
                            handler.sendEmptyMessage(2); // Notificar conexão estabelecida

                            // Processar stream de vídeo
                            processVideoStream();
                            return;

                        } catch (SocketTimeoutException e) {
                            Log.d(TAG, "Nenhum vídeo na porta " + port);
                            testSocket.close();
                        }

                    } catch (Exception e) {
                        Log.e(TAG, "Erro ao testar porta " + port + ": " + e.getMessage());
                    }
                }

                // Se não encontrou vídeo, tentar receber na mesma porta dos comandos
                Log.d(TAG, "Tentando receber vídeo na porta de comandos " + DRONE_COMMAND_PORT);
                try {
                    videoSocket = new DatagramSocket(DRONE_COMMAND_PORT + 1);
                    videoSocket.setSoTimeout(5000);
                    processVideoStream();
                } catch (Exception e) {
                    Log.e(TAG, "Falha final ao receber vídeo: " + e.getMessage());
                    handler.obtainMessage(3, "Vídeo não encontrado").sendToTarget();
                }
            }
        });
        videoReceiveThread.start();
    }

    private void processVideoStream() {
        byte[] buffer = new byte[65535];
        int noDataCounter = 0;

        while (isRunning && videoSocket != null) {
            try {
                DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
                videoSocket.receive(packet);

                byte[] frameData = Arrays.copyOf(packet.getData(), packet.getLength());
                frameCount++;
                noDataCounter = 0; // Reset contador

                // Log a cada 30 frames
                if (frameCount % 30 == 0) {
                    Log.d(TAG, "Frames recebidos: " + frameCount + " (último: " + frameData.length + " bytes)");
                }

                // Identificar e processar tipo de frame
                if (isJPEGFrame(frameData)) {
                    // Frame JPEG completo
                    Bitmap bitmap = BitmapFactory.decodeByteArray(frameData, 0, frameData.length);
                    if (bitmap != null) {
                        handler.obtainMessage(1, bitmap).sendToTarget();
                    }
                } else if (isH264Frame(frameData)) {
                    // Frame H.264 - precisaria decodificação
                    Log.d(TAG, "Frame H.264 detectado (" + frameData.length + " bytes)");
                    // TODO: Implementar decodificação H.264
                } else {
                    // Dados desconhecidos - pode ser parte de um frame
                    Log.d(TAG, "Dados recebidos: " + frameData.length + " bytes (tipo desconhecido)");
                }

            } catch (SocketTimeoutException e) {
                noDataCounter++;
                if (noDataCounter > 3) {
                    Log.w(TAG, "Timeout ao receber vídeo - tentando reconectar");
                    handler.obtainMessage(3, "Conexão perdida").sendToTarget();
                    break;
                }
            } catch (Exception e) {
                Log.e(TAG, "Erro ao processar vídeo: " + e.getMessage());
                break;
            }
        }
    }

    private boolean isJPEGFrame(byte[] data) {
        // JPEG começa com FF D8 e termina com FF D9
        return data != null && data.length > 2 &&
                data[0] == (byte)0xFF &&
                data[1] == (byte)0xD8;
    }

    private boolean isH264Frame(byte[] data) {
        // NAL unit H.264 começa com 00 00 00 01
        return data != null && data.length > 4 &&
                data[0] == 0 &&
                data[1] == 0 &&
                data[2] == 0 &&
                data[3] == 1;
    }

    private void displayFrame(Bitmap bitmap) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (jpegImageView != null) {
                    jpegImageView.setImageBitmap(bitmap);

                    if (!isConnected) {
                        isConnected = true;
                        updateStatusText("Status: Conectado (UDP)");
                        updateButtonStates();
                    }
                }
            }
        });
    }

    private void stopUDPConnection() {
        isRunning = false;

        if (commandThread != null) {
            commandThread.interrupt();
            try {
                commandThread.join(1000);
            } catch (InterruptedException e) {
                Log.e(TAG, "Erro ao parar thread de comando");
            }
        }

        if (videoReceiveThread != null) {
            videoReceiveThread.interrupt();
            try {
                videoReceiveThread.join(1000);
            } catch (InterruptedException e) {
                Log.e(TAG, "Erro ao parar thread de vídeo");
            }
        }

        if (commandSocket != null && !commandSocket.isClosed()) {
            commandSocket.close();
        }

        if (videoSocket != null && !videoSocket.isClosed()) {
            videoSocket.close();
        }
    }

    private void updateStatusText(final String text) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (statusTextView != null) {
                    statusTextView.setText(text);
                }
            }
        });
    }

    private void updateButtonStates() {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (buttonRecord != null) {
                    buttonRecord.setEnabled(isConnected);
                    buttonRecord.setAlpha(isConnected ? 1.0f : 0.5f);
                }

                if (buttonPhoto != null) {
                    buttonPhoto.setEnabled(isConnected && !isRecording);
                    buttonPhoto.setAlpha(isConnected && !isRecording ? 1.0f : 0.5f);
                }
            }
        });
    }

    private void capturePhoto() {
        if (!isConnected || jpegImageView == null) return;

        try {
            // Capturar bitmap atual da ImageView
            jpegImageView.setDrawingCacheEnabled(true);
            Bitmap bitmap = Bitmap.createBitmap(jpegImageView.getDrawingCache());
            jpegImageView.setDrawingCacheEnabled(false);

            if (bitmap != null) {
                // Salvar bitmap como arquivo
                String timestamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(new Date());
                File mediaDir = new File(getExternalFilesDir(null), "BsafeMedia/Images");
                if (!mediaDir.exists()) {
                    mediaDir.mkdirs();
                }

                File photoFile = new File(mediaDir, "IMG_" + timestamp + ".jpg");
                FileOutputStream fos = new FileOutputStream(photoFile);
                bitmap.compress(Bitmap.CompressFormat.JPEG, 90, fos);
                fos.close();

                lastMediaPath = photoFile.getAbsolutePath();
                handler.sendEmptyMessage(4); // Notificar foto salva

                Log.d(TAG, "Foto salva em: " + lastMediaPath);
            }
        } catch (Exception e) {
            Log.e(TAG, "Erro ao capturar foto: " + e.getMessage());
            Toast.makeText(this, "Erro ao salvar foto", Toast.LENGTH_SHORT).show();
        }
    }

    private void toggleRecording() {
        if (!isConnected) return;

        if (!isRecording) {
            // Iniciar gravação
            isRecording = true;
            buttonRecord.setImageResource(android.R.drawable.ic_media_pause);
            Toast.makeText(this, "Gravação iniciada", Toast.LENGTH_SHORT).show();
            // TODO: Implementar gravação de vídeo dos frames recebidos
        } else {
            // Parar gravação
            isRecording = false;
            buttonRecord.setImageResource(R.drawable.ic_record);
            Toast.makeText(this, "Gravação parada", Toast.LENGTH_SHORT).show();
        }

        updateButtonStates();
    }

    private void showFlashEffect() {
        if (flashImageView == null) return;

        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                flashImageView.setVisibility(View.VISIBLE);
                flashImageView.setAlpha(1f);
                flashImageView.animate()
                        .alpha(0f)
                        .setDuration(300)
                        .withEndAction(new Runnable() {
                            @Override
                            public void run() {
                                flashImageView.setVisibility(View.GONE);
                            }
                        });
            }
        });
    }

    private void showShareOption() {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (shareLayout != null) {
                    shareLayout.setVisibility(View.VISIBLE);
                    shareLayout.animate().alpha(1f).setDuration(300);
                }
            }
        });
    }

    private void shareLastMedia() {
        if (lastMediaPath == null) return;

        File fileToShare = new File(lastMediaPath);
        if (!fileToShare.exists()) {
            Toast.makeText(this, "Arquivo não encontrado", Toast.LENGTH_SHORT).show();
            return;
        }

        try {
            android.net.Uri uri = FileProvider.getUriForFile(this, FILE_PROVIDER_AUTHORITY, fileToShare);
            Intent shareIntent = new Intent(Intent.ACTION_SEND);
            shareIntent.setType("image/jpeg");
            shareIntent.putExtra(Intent.EXTRA_STREAM, uri);
            shareIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(shareIntent, "Compartilhar via"));
        } catch (Exception e) {
            Log.e(TAG, "Erro ao compartilhar: " + e.getMessage());
            Toast.makeText(this, "Não foi possível compartilhar", Toast.LENGTH_SHORT).show();
        }
    }
}