/*
 * Copyright (C) 2025 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.google.android.filament.instancedasset

import android.app.Activity
import android.os.Bundle
import android.util.Log
import android.view.Choreographer
import android.view.Surface
import android.view.SurfaceView

import com.google.android.filament.*
import com.google.android.filament.android.DisplayHelper
import com.google.android.filament.android.FilamentHelper
import com.google.android.filament.android.UiHelper
import com.google.android.filament.gltfio.*

import java.nio.ByteBuffer

/**
 * Demonstrates AssetLoader.createInstancedAsset() with 100 instances of a GLB model
 * arranged in a 10x10 grid.
 *
 * This sample uses the low-level Filament + gltfio API directly (no ModelViewer utility)
 * to exercise the instanced asset code path.
 */
class MainActivity : Activity() {

    companion object {
        init { Gltfio.init() }
        private const val TAG = "instanced-asset"
        private const val INSTANCE_COUNT = 100
        private const val GRID_SIZE = 10
        private const val SPACING = 3.0f
    }

    private lateinit var surfaceView: SurfaceView
    private lateinit var uiHelper: UiHelper
    private lateinit var displayHelper: DisplayHelper
    private lateinit var choreographer: Choreographer

    private lateinit var engine: Engine
    private lateinit var renderer: Renderer
    private lateinit var scene: Scene
    private lateinit var view: View
    private lateinit var camera: Camera

    private lateinit var assetLoader: AssetLoader
    private lateinit var materialProvider: MaterialProvider
    private lateinit var resourceLoader: ResourceLoader

    private var asset: FilamentAsset? = null
    private val instances = arrayOfNulls<FilamentInstance>(INSTANCE_COUNT)

    @Entity private var light = 0
    private var swapChain: SwapChain? = null
    private val frameScheduler = FrameCallback()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        surfaceView = SurfaceView(this)
        setContentView(surfaceView)

        choreographer = Choreographer.getInstance()
        displayHelper = DisplayHelper(this)

        setupSurfaceView()
        setupFilament()
        setupView()
        setupScene()
    }

    private fun setupSurfaceView() {
        uiHelper = UiHelper(UiHelper.ContextErrorPolicy.DONT_CHECK)
        uiHelper.renderCallback = SurfaceCallback()
        uiHelper.attachTo(surfaceView)
    }

    private fun setupFilament() {
        engine = Engine.create()
        renderer = engine.createRenderer()
        scene = engine.createScene()
        view = engine.createView()
        camera = engine.createCamera(engine.entityManager.create())
    }

    private fun setupView() {
        scene.skybox = Skybox.Builder().color(0.035f, 0.035f, 0.035f, 1.0f).build(engine)

        view.camera = camera
        view.scene = scene

        camera.setExposure(16.0f, 1.0f / 125.0f, 100.0f)

        // Pull camera back to see the full grid
        val gridCenter = (GRID_SIZE - 1) * SPACING / 2.0
        camera.lookAt(
            gridCenter, gridCenter * 0.8, gridCenter * 2.5,
            gridCenter, 0.0, gridCenter,
            0.0, 1.0, 0.0
        )
    }

    private fun setupScene() {
        // Create a directional light
        light = EntityManager.get().create()
        val (r, g, b) = Colors.cct(6_500.0f)
        LightManager.Builder(LightManager.Type.DIRECTIONAL)
            .color(r, g, b)
            .intensity(100_000.0f)
            .direction(0.0f, -0.5f, -1.0f)
            .castShadows(true)
            .build(engine, light)
        scene.addEntity(light)

        // Set up gltfio loaders
        materialProvider = UbershaderProvider(engine)
        assetLoader = AssetLoader(engine, materialProvider, EntityManager.get())
        resourceLoader = ResourceLoader(engine)

        // Load the GLB model as an instanced asset
        loadInstancedModel()
    }

    private fun loadInstancedModel() {
//        val buffer = readAsset("models/helmet.glb")
        val buffer = readAsset("models/sugarcube_corner.glb")

        Log.i(TAG, "Creating instanced asset with $INSTANCE_COUNT instances...")
        val filamentAsset = assetLoader.createInstancedAsset(buffer, instances)
        if (filamentAsset == null) {
            Log.e(TAG, "Failed to create instanced asset")
            return
        }
        asset = filamentAsset
        Log.i(TAG, "Instanced asset created successfully")

        // Load resources (textures, buffers, etc.)
        Log.i(TAG, "Loading resources...")
        resourceLoader.loadResources(filamentAsset)
        filamentAsset.releaseSourceData()
        Log.i(TAG, "Resources loaded")

        // Add the primary asset's renderable entities to the scene
        scene.addEntities(filamentAsset.entities)

        // Arrange instances in a grid and add each to the scene
        val tcm = engine.transformManager
        val bb = filamentAsset.boundingBox
        val halfExtent = bb.halfExtent
        val maxExtent = maxOf(halfExtent[0], halfExtent[1], halfExtent[2]) * 2.0f
        val scale = 1.0f / maxExtent

        for (i in instances.indices) {
            val instance = instances[i] ?: continue

            val row = i / GRID_SIZE
            val col = i % GRID_SIZE
            val x = col * SPACING
            val z = row * SPACING

            // Set transform: scale to unit size, translate to grid position
            val transform = FloatArray(16).apply {
                // Identity matrix with scale
                this[0] = scale;  this[5] = scale;  this[10] = scale; this[15] = 1.0f
                // Translation
                this[12] = x; this[13] = 0.0f; this[14] = z
            }

            val ti = tcm.getInstance(instance.root)
            if (ti != 0) {
                tcm.setTransform(ti, transform)
            }

            // Add instance entities to the scene
            scene.addEntities(instance.entities)
        }

        Log.i(TAG, "All $INSTANCE_COUNT instances added to scene")
    }

    private fun readAsset(assetName: String): ByteBuffer {
        val input = assets.open(assetName)
        val bytes = ByteArray(input.available())
        input.read(bytes)
        input.close()
        return ByteBuffer.wrap(bytes)
    }

    override fun onResume() {
        super.onResume()
        choreographer.postFrameCallback(frameScheduler)
    }

    override fun onPause() {
        super.onPause()
        choreographer.removeFrameCallback(frameScheduler)
    }

    override fun onDestroy() {
        super.onDestroy()
        choreographer.removeFrameCallback(frameScheduler)

        uiHelper.detach()

        // Clean up model
        asset?.let { a ->
            scene.removeEntities(a.entities)
            for (instance in instances) {
                instance?.let { scene.removeEntities(it.entities) }
            }
            assetLoader.destroyAsset(a)
        }
        resourceLoader.destroy()
        materialProvider.destroyMaterials()
        assetLoader.destroy()

        // Clean up Filament resources
        engine.destroyEntity(light)
        engine.destroyRenderer(renderer)
        engine.destroyView(view)
        engine.destroyScene(scene)
        engine.destroyCameraComponent(camera.entity)

        val entityManager = EntityManager.get()
        entityManager.destroy(light)
        entityManager.destroy(camera.entity)

        engine.destroy()
    }

    inner class FrameCallback : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            choreographer.postFrameCallback(this)

            if (uiHelper.isReadyToRender) {
                if (renderer.beginFrame(swapChain!!, frameTimeNanos)) {
                    renderer.render(view)
                    renderer.endFrame()
                }
            }
        }
    }

    inner class SurfaceCallback : UiHelper.RendererCallback {
        override fun onNativeWindowChanged(surface: Surface) {
            swapChain?.let { engine.destroySwapChain(it) }
            swapChain = engine.createSwapChain(surface)
            displayHelper.attach(renderer, surfaceView.display)
        }

        override fun onDetachedFromSurface() {
            displayHelper.detach()
            swapChain?.let {
                engine.destroySwapChain(it)
                engine.flushAndWait()
                swapChain = null
            }
        }

        override fun onResized(width: Int, height: Int) {
            val aspect = width.toDouble() / height.toDouble()
            camera.setProjection(45.0, aspect, 0.1, 200.0, Camera.Fov.VERTICAL)
            view.viewport = Viewport(0, 0, width, height)
            FilamentHelper.synchronizePendingFrames(engine)
        }
    }
}
